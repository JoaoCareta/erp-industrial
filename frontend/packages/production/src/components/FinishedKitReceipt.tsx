import { kits } from "@erp/shared/format/quantity";
import React, { useState } from "react";
import { refusalDetail } from "@erp/shared/api/http";
import { useIdempotentCommand } from "@erp/shared/commands/useIdempotentCommand";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useCommandKey } from "@erp/shared/session/PlantSession";
import { productionPaths, receiveKits, type FinishedBalance } from "../api";
import { receiptNote } from "../domain/corrections";
import { parseReceipt, type ReceiptIntent } from "../domain/intents";
import { focusOnMount, quiet } from "@erp/shared/ui/forms";
import { ProductionError } from "./common";

type Props = { orderId: string; canReceive: boolean; closed?: boolean; onReceived?: () => void };

/**
 * Na OS encerrada, o que não entrou se separa em produzido e não recebido, perdido no roteiro e não produzido (R2-09): somam o
 * lote com os recebidos.
 */
function ClosedTotals({ totals }: Readonly<{ totals: FinishedBalance }>) {
  const unreceived = Math.max(0, (totals.produced ?? totals.received) - totals.received);
  const rows: [string, number][] = [
    ["Produzidas e não recebidas", unreceived],
    ["Perdidas no roteiro", totals.lost ?? 0],
    ["Unidades não produzidas", Math.max(0, totals.remaining - unreceived)],
  ];
  return rows.map(([label, value]) => (
    <div key={label}>
      <dt>{label}</dt>
      <dd>{value}</dd>
    </div>
  ));
}

/** O "Por conferir": as unidades que a conferência interna aceita agora, e não o lote que falta (T2-09, T2-12). */
const checkable = (totals: FinishedBalance) => totals.checkable ?? totals.remaining;

function Totals({ totals, closed }: Readonly<{ totals: FinishedBalance; closed: boolean }>) {
  return (
    <>
      <progress
        aria-label="Unidades conferidas no lote"
        value={totals.received}
        max={totals.received + totals.remaining}
      />
      <dl className="order-log">
        <div>
          <dt>Recebidas desta OS</dt>
          <dd>{totals.received}</dd>
        </div>
        {closed ? (
          <ClosedTotals totals={totals} />
        ) : (
          <div>
            <dt>Por conferir</dt>
            <dd>{checkable(totals)}</dd>
          </div>
        )}
        <div>
          <dt>Saldo do produto na fábrica</dt>
          <dd>{kits(totals.stock)}</dd>
        </div>
      </dl>
    </>
  );
}

type FormProps = {
  max: number;
  batch: ReceiptIntent | null;
  busy: boolean;
  editing: boolean;
  setEditing: (editing: boolean) => void;
  amount: string;
  setAmount: (amount: string) => void;
  receive: () => void;
};

/** Zero, negativo ou fracionado: o campo pede um inteiro de 1 em diante. */
const notWhole = (amount: string) => Number(amount) < 1 || !Number.isInteger(Number(amount));

const receiptRefusal = (over: boolean, max: number) =>
  over
    ? "A conferência cabe até " + kits(max) + ": é o que está em «Por conferir»."
    : "Informe um número inteiro de 1 a " + kits(max) + ".";

function ReceiptForm({ max, batch, busy, editing, setEditing, amount, setAmount, receive }: Readonly<FormProps>) {
  // Terceiro dia, Q2-05: a conferência passa do "Por conferir"; a frase é da tela, e o navegador não abre a bolha dele.
  const over = Number(amount) > max;
  const refused = !batch && amount !== "" && (over || notWhole(amount));
  if (!editing && !batch)
    return (
      <button className="order-action" onClick={() => setEditing(true)}>
        Conferir produtos
      </button>
    );
  return (
    <form
      className="order-confirm order-form"
      onSubmit={(e) => {
        e.preventDefault();
        receive();
      }}
    >
      <label>
        Unidades conferidas{" "}
        <input
          ref={focusOnMount}
          required
          type="number"
          min="1"
          max={max}
          step="1"
          value={batch?.quantity ?? amount}
          disabled={!!batch}
          aria-invalid={refused || undefined}
          onInvalid={quiet(refused)}
          onChange={(e) => setAmount(e.target.value)}
        />
      </label>
      {refused && <p role="alert">{receiptRefusal(over, max)}</p>}
      <button type="submit" disabled={busy}>
        {batch ? "Reenviar conferência" : "Confirmar entrada"}
      </button>
      {!batch && (
        <button type="button" onClick={() => setEditing(false)}>
          Cancelar
        </button>
      )}
    </form>
  );
}

/** Conferência de produtos acabados com a mesma chave até o servidor confirmar ou recusar. */
export function FinishedKitReceipt({ orderId, canReceive, closed = false, onReceived }: Readonly<Props>) {
  const api = useApi();
  const balance = useRead<FinishedBalance>(api, productionPaths.finishedReceipts(orderId));
  const command = useIdempotentCommand(useCommandKey("production.receive", orderId), parseReceipt);
  const [editing, setEditing] = useState(false);
  const [amount, setAmount] = useState("");
  const [message, setMessage] = useState("");
  const batch = command.pending;
  async function receive() {
    setMessage("");
    const intent: ReceiptIntent = batch ?? { id: crypto.randomUUID(), quantity: Number(amount) };
    const outcome = await command.submit(intent, (i) => receiveKits(api, orderId, i));
    if (outcome.status === "confirmed") {
      balance.setValue(outcome.result);
      setAmount("");
      setEditing(false);
      onReceived?.();
      setMessage("Entrada confirmada de " + kits(Number(intent.quantity)) + "." + receiptNote(outcome.result.missing));
    } else if (outcome.status === "refused") {
      balance.refresh();
      setMessage("Entrada recusada. " + refusalDetail(outcome.error, "Confira o saldo e a permissão de conferência."));
    } else if (outcome.status === "unconfirmed") setMessage("Reenvie a mesma conferência para confirmar a entrada.");
  }
  const totals = balance.value;
  return (
    <section className="order-stage finished-kits" aria-label="Conferência de acabados">
      <span className="order-label">Estoque de acabados</span>
      <h2>Conferência de produtos acabados</h2>
      {totals === "error" ? (
        <ProductionError retry={balance.reload} />
      ) : (
        totals && (
          <>
            <Totals totals={totals} closed={closed} />
            {canReceive && (batch || checkable(totals) > 0) && (
              <ReceiptForm
                max={checkable(totals)}
                batch={batch}
                busy={command.busy}
                editing={editing}
                setEditing={setEditing}
                amount={amount}
                setAmount={setAmount}
                receive={() => void receive()}
              />
            )}
          </>
        )
      )}
      {message && (
        <p className="order-confirm">
          <output>{message}</output>
        </p>
      )}
    </section>
  );
}
