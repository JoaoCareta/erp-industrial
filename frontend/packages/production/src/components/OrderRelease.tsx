import React, { useRef, useState } from "react";
import { ApiError, refusalDetail, Status } from "@erp/shared/api/http";
import { formatDateTime } from "@erp/shared/format/dates";
import { useRead } from "@erp/shared/reads/useRead";
import { integerFormat } from "@erp/shared/format/quantity";
import { routes } from "@erp/shared/navigation/routes";
import { useAllowed, useApi, useNavigate, usePermission, useTimeZone } from "@erp/shared/session/PlantSession";
import { focusOnMount } from "@erp/shared/ui/forms";
import { productionPaths, releaseOrder } from "../api";
import { lotUnit, missing, releaseHeading, releaseText, type MaterialAvailability, type Order } from "../domain/order";

function releaseFailure(error: unknown): string {
  if (error instanceof ApiError && error.status === Status.CONFLICT)
    return "A reserva foi recusada. " + refusalDetail(error, "Confira o saldo disponível dos materiais no Estoque.");
  if (error instanceof ApiError && error.refused)
    return "A liberação foi recusada. " + refusalDetail(error, "Confira a OS atualizada.");
  return "Não foi possível confirmar a liberação. Tente novamente para conferir o resultado.";
}

/**
 * "Liberar mesmo assim" (composição, 5.5a): libera reservando só o disponível; com a falta já na tela, na primeira
 * confirmação (dia na fábrica, A2-29), e, sem ela, depois da recusa por falta.
 */
function ReleaseAnyway({
  busy,
  confirm,
  ask,
  release,
}: Readonly<{ busy: boolean; confirm: boolean; ask: () => void; release: () => void }>) {
  if (!confirm)
    return (
      <button type="button" disabled={busy} onClick={ask}>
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

/**
 * Se a confirmação oferece "Liberar mesmo assim": depois da recusa por falta ([refused]) ou, dia na fábrica, A2-29, com a
 * falta que a faixa "Faltam materiais" mostra, lida ao abrir a confirmação.
 */
function useReleaseAnyway(order: Order, open: boolean, refused: boolean) {
  const path = open && order.materials.length > 0 ? productionPaths.materials(order.id) : null;
  const rows = useRead<MaterialAvailability[]>(useApi(), path).value;
  return refused || (Array.isArray(rows) && missing(rows).length > 0);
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

function BoardLink({ order }: Readonly<{ order: Order }>) {
  const navigate = useNavigate();
  const canOpenBoard = useAllowed("board.open", "production.read");
  if (order.status !== "released" || !canOpenBoard) return null;
  return (
    <button type="button" onClick={() => navigate(routes.kanban({ orderId: order.id }))}>
      Acompanhar etapas
    </button>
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
  const canRelease = usePermission("production.release") && !order.partial;
  const [confirm, setConfirm] = useState(false);
  const [busy, setBusy] = useState(false);
  const sending = useRef(false);
  const [error, setError] = useState("");
  const [short, setShort] = useState(false);
  /** "Liberar mesmo assim" já pedido: o amarelo passa para a confirmação com falta, um só por decisão. */
  const [lacking, setLacking] = useState(false);
  const anyway = useReleaseAnyway(order, confirm, short);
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
      <h2>{releaseHeading(order, started)}</h2>
      {/* Na OS liberada a frase é da folha impressa: na tela, a falta tem um aviso só, no alto, e as abas dizem o resto. */}
      <p className={order.status === "released" ? "print-only" : undefined}>{releaseText(order)}</p>
      <BoardLink order={order} />
      {canRelease &&
        order.status === "draft" &&
        (confirm ? (
          <fieldset className="order-confirm" aria-label="Confirmar reserva dos materiais">
            <p>
              {order.materials.length ? "Confirmar a reserva" : "Confirmar a liberação"} para {amount}?
            </p>
            {error && (
              <p role="alert" className="field-refusal">
                {error}
              </p>
            )}
            {anyway && (
              <ReleaseAnyway
                busy={busy}
                confirm={lacking}
                ask={() => setLacking(true)}
                release={() => void release(true)}
              />
            )}
            <div className="row">
              <button
                type="button"
                className={lacking ? undefined : "order-action"}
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
                  setLacking(false);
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
