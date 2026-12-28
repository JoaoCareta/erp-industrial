import { integerFormat, kits } from "@erp/shared/format/quantity";
import React, { useState, type ReactNode } from "react";
import { refusalDetail, unansweredText } from "@erp/shared/api/http";
import { counted, pluralOf } from "@erp/shared/domain/plural";
import { useIdempotentCommand } from "@erp/shared/commands/useIdempotentCommand";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useCommandKey } from "@erp/shared/session/PlantSession";
import { productionPaths, receiveKits, type FinishedBalance } from "../api";
import { receiptNote } from "../domain/corrections";
import { parseReceipt, type ReceiptIntent } from "../domain/intents";
import { ProductionError } from "./common";
import { FinishedReceiptForm } from "./FinishedReceiptForm";

/** [bundle]: a OS do kit de produtos, em que a perda devolve os produtos da unidade ao estoque de acabados (A1). */
type Props = {
  orderId: string;
  canReceive: boolean;
  closed?: boolean;
  bundle?: boolean;
  onReceived?: () => void;
  /** Muda depois de uma correção: o saldo relê e a confirmação da conferência anterior sai. */
  revision?: number;
  /** A correção da conferência, dentro do mesmo cartão. */
  children?: ReactNode;
};

/** As perdas fora do roteiro da fábrica, só quando a OS as tem: depois dele (A1) e no terceiro (achado 8 do manual). */
const otherLosses = (totals: FinishedBalance): [string, number][] =>
  (
    [
      ["Perdidas depois do roteiro", totals.finishedLost ?? 0],
      ["Perdidas no terceiro", totals.partnerLost ?? 0],
    ] satisfies [string, number][]
  ).filter(([, count]) => count > 0);

function Rows({ rows }: Readonly<{ rows: [string, number][] }>) {
  return rows.map(([label, value]) => (
    <div key={label}>
      <dt>{label}</dt>
      <dd>{integerFormat.format(value)}</dd>
    </div>
  ));
}

/**
 * Na OS encerrada, o que não entrou se separa em produzido e não recebido, perdido no roteiro, perdido depois dele (A1) ou
 * no terceiro e não produzido (R2-09): somam o lote com os recebidos. A perda no terceiro que o complemento repôs passa dele.
 */
function ClosedTotals({ totals }: Readonly<{ totals: FinishedBalance }>) {
  const lostAfter = totals.finishedLost ?? 0;
  const unreceived = Math.max(0, (totals.produced ?? totals.received) - totals.received - lostAfter);
  const rows: [string, number][] = [
    ["Produzidas e não recebidas", unreceived],
    ["Perdidas no roteiro", totals.lost ?? 0],
    ...otherLosses(totals),
    ["Unidades não produzidas", Math.max(0, totals.remaining - unreceived)],
  ];
  return <Rows rows={rows} />;
}

/** O "Por conferir": as unidades que a conferência interna aceita agora, e não o lote que falta (T2-09, T2-12). */
const checkable = (totals: FinishedBalance) => totals.checkable ?? totals.remaining;

function Totals({ totals, closed }: Readonly<{ totals: FinishedBalance; closed: boolean }>) {
  return (
    <>
      <progress
        aria-label="Unidades conferidas no lote"
        value={totals.received}
        max={totals.received + totals.remaining + (totals.finishedLost ?? 0)}
      />
      <dl className="order-log">
        <div>
          <dt>Recebidas desta OS</dt>
          <dd>{integerFormat.format(totals.received)}</dd>
        </div>
        {closed ? (
          <ClosedTotals totals={totals} />
        ) : (
          <Rows rows={[["Por conferir", checkable(totals)], ...otherLosses(totals)]} />
        )}
        <div>
          <dt>Saldo do produto na fábrica</dt>
          <dd>{kits(totals.stock)}</dd>
        </div>
      </dl>
    </>
  );
}

/** Na OS de kit, a perda devolve os produtos das unidades perdidas ao estoque de acabados (A1). */
const productsBack = (lost: number, bundle: boolean) =>
  bundle ? " Os produtos " + pluralOf(lost, "dela", "delas") + " voltaram ao estoque de acabados." : "";

/** A confirmação diz as conferidas, a perda depois do roteiro ou as duas, como na conferência do intermediário (A1). */
function confirmation({ quantity, lost = 0 }: ReceiptIntent, bundle: boolean, missing: number | null | undefined) {
  if (!lost) return "Entrada confirmada de " + kits(quantity) + "." + receiptNote(missing);
  const back = productsBack(lost, bundle);
  if (!quantity) return "Perda apontada de " + kits(lost) + "." + back;
  const parts = counted(quantity, "conferida", "conferidas") + " · " + counted(lost, "perdida", "perdidas");
  return "Entrada confirmada: " + parts + "." + back + receiptNote(missing);
}

/** Conferência de produtos acabados com a mesma chave até o servidor confirmar ou recusar. */
export function FinishedKitReceipt({
  orderId,
  canReceive,
  closed = false,
  bundle = false,
  onReceived,
  revision = 0,
  children,
}: Readonly<Props>) {
  const api = useApi();
  const balance = useRead<FinishedBalance>(api, productionPaths.finishedReceipts(orderId), revision);
  const command = useIdempotentCommand(useCommandKey("production.receive", orderId), parseReceipt);
  const [editing, setEditing] = useState(false);
  const [amount, setAmount] = useState("");
  const [lost, setLost] = useState("0");
  const [said, setSaid] = useState({ text: "", revision });
  const setMessage = (text: string) => setSaid({ text, revision });
  const message = said.revision === revision ? said.text : "";
  const batch = command.pending;
  async function receive() {
    setMessage("");
    const typed = { id: crypto.randomUUID(), quantity: Number(amount) };
    const intent: ReceiptIntent = batch ?? (Number(lost) > 0 ? { ...typed, lost: Number(lost) } : typed);
    const outcome = await command.submit(intent, (i) => receiveKits(api, orderId, i));
    if (outcome.status === "confirmed") {
      balance.setValue(outcome.result);
      setAmount("");
      setLost("0");
      setEditing(false);
      onReceived?.();
      setMessage(confirmation(intent, bundle, outcome.result.missing));
    } else if (outcome.status === "refused") {
      balance.refresh();
      const refused = intent.quantity ? "Entrada recusada. " : "Perda recusada. ";
      setMessage(refused + refusalDetail(outcome.error, "Confira o saldo e a permissão de conferência."));
    } else if (outcome.status === "unconfirmed")
      setMessage(unansweredText(outcome.error, "Reenvie a mesma conferência para confirmar a entrada."));
  }
  const totals = balance.value;
  return (
    <section className="order-stage finished-kits" aria-label="Conferência de acabados">
      <h2>Conferência de produtos acabados</h2>
      {totals === "error" ? (
        <ProductionError retry={balance.reload} part="a conferência de acabados" />
      ) : (
        totals && (
          <>
            <Totals totals={totals} closed={closed} />
            {canReceive && (batch || checkable(totals) > 0) && (
              <FinishedReceiptForm
                max={checkable(totals)}
                lossAllowed={!!totals.finishedLossAllowed}
                batch={batch}
                busy={command.busy}
                editing={editing}
                setEditing={setEditing}
                amount={amount}
                setAmount={setAmount}
                lost={lost}
                setLost={setLost}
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
      {children}
    </section>
  );
}
