import React, { useRef, useState } from "react";
import { ApiError, refusalDetail, Status, unansweredText } from "@erp/shared/api/http";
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
  return unansweredText(error, "Não foi possível confirmar a liberação. Tente novamente para conferir o resultado.");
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
 * Na OS liberada a frase é da folha impressa: na tela, a falta tem um aviso só, no alto, e as abas dizem o resto. Na encerrada,
 * o motivo tem rótulo na tela, e a folha segue como sempre saiu.
 */
function ReleaseNote({ order }: Readonly<{ order: Order }>) {
  return (
    <p className={order.status === "released" ? "print-only" : undefined}>
      {!order.partial && order.closureReason && <span className="no-print">Motivo: </span>}
      {releaseText(order)}
    </p>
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

/** Falta material: pela leitura de agora ou, antes de ela chegar, pelo que a tela já sabia ([lacking]). */
function useShort(order: Order, lacking: boolean) {
  const path = order.materials.length > 0 ? productionPaths.materials(order.id) : null;
  const { value, refresh } = useRead<MaterialAvailability[]>(useApi(), path);
  return { short: Array.isArray(value) ? missing(value).length > 0 : lacking, refresh };
}

/**
 * A confirmação da liberação. Com a falta conhecida ([lacking] ao abrir; depois, a leitura de agora), só o caminho que funciona:
 * "Liberar mesmo assim" (composição, 5.5a; dia na fábrica, A2-29) e a confirmação dele. Sem ela, "Confirmar liberação"; se o saldo
 * mudou, o servidor recusa, a falta é lida de novo e "Liberar mesmo assim" aparece. O PUT é idempotente pelo estado da OS, então
 * o reenvio após uma resposta perdida devolve a OS já liberada.
 */
function ReleaseConfirm({
  order,
  lacking,
  update,
  close,
}: Readonly<{ order: Order; lacking: boolean; update: (order: Order) => void; close: () => void }>) {
  const api = useApi();
  const now = useShort(order, lacking);
  const [busy, setBusy] = useState(false);
  const sending = useRef(false);
  const [error, setError] = useState("");
  const [refused, setRefused] = useState(false);
  const [asked, setAsked] = useState(false);
  const short = asked || now.short;
  const amount = integerFormat.format(order.quantity) + " " + lotUnit(order);
  async function release() {
    if (sending.current) return;
    sending.current = true;
    setBusy(true);
    setError("");
    try {
      update(await releaseOrder(api, order.id, asked));
      close();
    } catch (reason) {
      setError(releaseFailure(reason));
      if (reason instanceof ApiError && reason.status === Status.CONFLICT) {
        setRefused(true);
        now.refresh();
      }
    } finally {
      sending.current = false;
      setBusy(false);
    }
  }
  const ask = short && !asked;
  const known = asked ? "Confirmar liberação com falta" : "Liberar mesmo assim";
  const label = short ? known : "Confirmar liberação";
  return (
    <fieldset className="order-confirm" aria-label="Confirmar reserva dos materiais">
      <p>
        {order.materials.length ? "Confirmar a reserva" : "Confirmar a liberação"} para {amount}?
      </p>
      {error && (
        <p role="alert" className="field-refusal">
          {error}
        </p>
      )}
      {short && <p>A OS será liberada com falta: reserva só o disponível de cada material e mostra o que faltou.</p>}
      <div className="row">
        <button
          type="button"
          className="order-action"
          ref={focusOnMount}
          disabled={busy}
          aria-busy={busy}
          onClick={(e) => {
            // O segundo clique de um clique duplo não vale como a confirmação, que aparece no mesmo lugar.
            if (e.detail > 1) return;
            if (ask) setAsked(true);
            else void release();
          }}
        >
          {busy ? "Liberando…" : label}
        </button>
        {refused && !short && (
          <button type="button" disabled={busy} onClick={() => setAsked(true)}>
            Liberar mesmo assim
          </button>
        )}
        <button type="button" disabled={busy} onClick={close}>
          Cancelar
        </button>
      </div>
    </fieldset>
  );
}

/** Liberar a OS em rascunho; quem não libera lê o porquê. */
function DraftRelease({ order, lacking, update }: Readonly<Pick<Props, "order" | "lacking" | "update">>) {
  const canRelease = usePermission("production.release");
  const [confirm, setConfirm] = useState(false);
  if (!canRelease) return <p className="no-print">Seu acesso não permite liberar OS.</p>;
  if (confirm)
    return <ReleaseConfirm order={order} lacking={lacking} update={update} close={() => setConfirm(false)} />;
  return (
    <button type="button" className="order-action" onClick={() => setConfirm(true)}>
      Liberar OS
    </button>
  );
}

/** [lacking]: a tela já mostra "Faltam materiais". */
type Props = { order: Order; started: boolean; lacking: boolean; update: (order: Order) => void };

/** Liberação da OS: reserva os materiais da ficha. */
export function OrderRelease({ order, started, lacking, update }: Readonly<Props>) {
  return (
    <section className="order-stage" aria-label="Liberação da ordem">
      <h2>{releaseHeading(order, started)}</h2>
      <ReleaseNote order={order} />
      <BoardLink order={order} />
      {order.status === "draft" && !order.partial && <DraftRelease order={order} lacking={lacking} update={update} />}
      <History order={order} />
    </section>
  );
}
