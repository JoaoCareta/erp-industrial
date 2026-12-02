import React from "react";
import { formatDateTime } from "../../shared/format/dates";
import { displayQuantity as display } from "../../shared/format/quantity";
import { useRead } from "../../shared/reads/useRead";
import { useApi, usePermission, useTimeZone } from "../../shared/session/PlantSession";
import { ReadError } from "../../shared/ui/ReadError";
import { stockPaths } from "../api";
import { movementTitles, STOCK_READ_ERROR, type Balance, type StockMaterial } from "../domain/movements";
import { MaterialLedger } from "./MaterialLedger";
import { StockEntry } from "./StockEntry";
import { useStockCommand } from "./useStockCommand";

function Balances({ balance: { physical, reserved, available, unitCode } }: { balance: Balance }) {
  return (
    <dl className="stock-balances" aria-label="Saldos do material">
      <div>
        <dt>Físico</dt>
        <dd>{display(physical, unitCode)}</dd>
      </div>
      <div>
        <dt>Reservado</dt>
        <dd>{display(reserved, unitCode)}</dd>
      </div>
      <div>
        <dt>Disponível</dt>
        <dd>{display(available, unitCode)}</dd>
      </div>
    </dl>
  );
}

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
  const canWrite = usePermission("stock.write");
  const timeZone = useTimeZone();
  const stock = useRead<Balance>(api, stockPaths.material(material.id));
  const balance = stock.value && stock.value !== "error" ? stock.value : null;
  const { open, pending, busy, notice, source, confirm, send } = useStockCommand(material.id, balance, stock);
  if (!stock.value) return <p role="status">Consultando saldo…</p>;
  if (!balance) return <ReadError retry={stock.reload} message={STOCK_READ_ERROR} />;
  const formatDate = (instant: string) => formatDateTime(instant, timeZone);
  const originLabels = new Map(
    balance.movements.map((m) => [m.requestId, movementTitles[m.kind] + " · " + formatDate(m.occurredAt)]),
  );
  return (
    <div className="stock-detail">
      <Balances balance={balance} />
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
            unitId={material.unitId}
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
