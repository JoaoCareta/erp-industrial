import React, { useRef, useState } from "react";
import { ApiError, refusalDetail, Status } from "@erp/shared/api/http";
import { formatDateTime } from "@erp/shared/format/dates";
import { integerFormat } from "@erp/shared/format/quantity";
import { routes } from "@erp/shared/navigation/routes";
import { useAllowed, useApi, useNavigate, usePermission, useTimeZone } from "@erp/shared/session/PlantSession";
import { focusOnMount } from "@erp/shared/ui/forms";
import { releaseOrder } from "../api";
import { lotUnit, releaseHeading, releaseText, type Order } from "../domain/order";

function releaseFailure(error: unknown): string {
  if (error instanceof ApiError && error.status === Status.CONFLICT)
    return "A reserva foi recusada. " + refusalDetail(error, "Confira o saldo disponível dos materiais no Estoque.");
  if (error instanceof ApiError && error.refused)
    return "A liberação foi recusada. " + refusalDetail(error, "Confira a OS atualizada.");
  return "Não foi possível confirmar a liberação. Tente novamente para conferir o resultado.";
}

/** "Liberar mesmo assim" (composição, 5.5a): depois da recusa por falta, libera reservando só o disponível. */
function ReleaseAnyway({ busy, release }: Readonly<{ busy: boolean; release: () => void }>) {
  const [confirm, setConfirm] = useState(false);
  if (!confirm)
    return (
      <button type="button" disabled={busy} onClick={() => setConfirm(true)}>
        Liberar mesmo assim
      </button>
    );
  return (
    <>
      <p>A OS será liberada com falta: reserva só o disponível de cada material e mostra o que faltou.</p>
      <button type="button" className="order-action" disabled={busy} onClick={release}>
        Confirmar liberação com falta
      </button>
    </>
  );
}

function History({ order }: Readonly<{ order: Order }>) {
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
      {order.releasedAt && (
        <div>
          <dt>Liberação</dt>
          <dd>
            <time dateTime={order.releasedAt}>{format(order.releasedAt)}</time>
          </dd>
        </div>
      )}
      {order.closedAt && (
        <div>
          <dt>Encerramento</dt>
          <dd>
            <time dateTime={order.closedAt}>{format(order.closedAt)}</time>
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
}: Readonly<{
  order: Order;
  started: boolean;
  update: (order: Order) => void;
}>) {
  const api = useApi();
  const navigate = useNavigate();
  const canRelease = usePermission("production.release") && !order.partial;
  const canOpenBoard = useAllowed("board.open", "production.read");
  const [confirm, setConfirm] = useState(false);
  const [busy, setBusy] = useState(false);
  const sending = useRef(false);
  const [error, setError] = useState("");
  const [short, setShort] = useState(false);
  const amount = integerFormat.format(order.quantity) + " " + lotUnit(order);
  async function release(withShortage = false) {
    if (sending.current) return;
    sending.current = true;
    setBusy(true);
    setError("");
    try {
      update(await releaseOrder(api, order.id, withShortage));
      setConfirm(false);
    } catch (reason) {
      setError(releaseFailure(reason));
      setShort(reason instanceof ApiError && reason.status === Status.CONFLICT);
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
          <fieldset className="order-confirm" aria-label="Confirmar reserva dos materiais">
            <p>
              {order.materials.length ? "Confirmar a reserva" : "Confirmar a liberação"} para {amount}?
            </p>
            {error && <p role="alert">{error}</p>}
            {short && <ReleaseAnyway busy={busy} release={() => void release(true)} />}
            <div className="row">
              <button
                type="button"
                className="order-action"
                ref={focusOnMount}
                disabled={busy}
                onClick={() => void release()}
              >
                {busy ? "Liberando…" : "Confirmar liberação"}
              </button>
              <button
                type="button"
                disabled={busy}
                onClick={() => {
                  setConfirm(false);
                  setError("");
                  setShort(false);
                }}
              >
                Cancelar
              </button>
            </div>
          </fieldset>
        ) : (
          <button type="button" className="order-action" onClick={() => setConfirm(true)}>
            Liberar OS
          </button>
        ))}
      <History order={order} />
    </section>
  );
}
