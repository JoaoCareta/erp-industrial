import React, { useRef, useState } from "react";
import { ApiError, refusalDetail } from "../../shared/api/http";
import { formatDateTime } from "../../shared/format/dates";
import { integerFormat } from "../../shared/format/quantity";
import { routes } from "../../shared/navigation/routes";
import { useAllowed, useApi, useNavigate, usePermission, useTimeZone } from "../../shared/session/PlantSession";
import { releaseOrder } from "../api";
import { lotUnit, releaseHeading, releaseText, type Order } from "../domain/order";

function releaseFailure(error: unknown): string {
  if (error instanceof ApiError && error.status === 409)
    return "A reserva foi recusada. " + refusalDetail(error, "Confira o saldo disponível dos materiais no Estoque.");
  if (error instanceof ApiError && error.refused)
    return "A liberação foi recusada. " + refusalDetail(error, "Confira a OS atualizada.");
  return "Não foi possível confirmar a liberação. Tente novamente para conferir o resultado.";
}

function History({ order }: { order: Order }) {
  const timeZone = useTimeZone();
  const format = (instant: string) => formatDateTime(instant, timeZone);
  return (
    <dl className="order-log" aria-label="Histórico da OS">
      <div>
        <dt>Criação</dt>
        <dd>
          <time dateTime={order.createdAt}>{format(order.createdAt)}</time>
        </dd>
      </div>
      {order.closedAt && (
        <div>
          <dt>Encerramento</dt>
          <dd>{format(order.closedAt)}</dd>
        </div>
      )}
      {order.releasedAt && (
        <div>
          <dt>Liberação</dt>
          <dd>
            <time dateTime={order.releasedAt}>{format(order.releasedAt)}</time>
          </dd>
        </div>
      )}
    </dl>
  );
}

/**
 * Liberação da OS: reserva os materiais da ficha. O PUT é idempotente pelo estado da OS, então o
 * reenvio após uma resposta perdida devolve a OS já liberada.
 */
export function OrderRelease({
  order,
  started,
  update,
}: {
  order: Order;
  started: boolean;
  update: (order: Order) => void;
}) {
  const api = useApi();
  const navigate = useNavigate();
  const canRelease = usePermission("production.release") && !order.partial;
  const canOpenBoard = useAllowed("board.open", "production.read");
  const [confirm, setConfirm] = useState(false);
  const [busy, setBusy] = useState(false);
  const sending = useRef(false);
  const [error, notify] = useState("");
  const amount = integerFormat.format(order.quantity) + " " + lotUnit(order);
  async function release() {
    if (sending.current) return;
    sending.current = true;
    setBusy(true);
    notify("");
    try {
      update(await releaseOrder(api, order.id));
      setConfirm(false);
    } catch (reason) {
      notify(releaseFailure(reason));
    } finally {
      sending.current = false;
      setBusy(false);
    }
  }
  return (
    <section className="order-stage" aria-label="Liberação da ordem">
      <span className="order-label">{started ? "Execução da ordem" : "Liberação da ordem"}</span>
      <h2>{releaseHeading(order, started)}</h2>
      <p>{releaseText(order)}</p>
      {order.status === "released" && canOpenBoard && (
        <button type="button" className="order-action" onClick={() => navigate(routes.kanban({ orderId: order.id }))}>
          Acompanhar etapas
        </button>
      )}
      {canRelease &&
        order.status === "draft" &&
        (confirm ? (
          <div className="order-confirm" role="group" aria-label="Confirmar reserva dos materiais">
            <p>
              {order.materials.length ? "Confirmar a reserva" : "Confirmar a liberação"} para {amount}?
            </p>
            {error && <p role="alert">{error}</p>}
            <div className="row">
              <button type="button" className="order-action" autoFocus disabled={busy} onClick={() => void release()}>
                {busy ? "Liberando…" : "Confirmar liberação"}
              </button>
              <button
                type="button"
                disabled={busy}
                onClick={() => {
                  setConfirm(false);
                  notify("");
                }}
              >
                Cancelar
              </button>
            </div>
          </div>
        ) : (
          <button type="button" className="order-action" onClick={() => setConfirm(true)}>
            Liberar OS
          </button>
        ))}
      <History order={order} />
    </section>
  );
}
