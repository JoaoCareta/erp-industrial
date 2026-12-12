import { pluralOf } from "@erp/shared/domain/plural";
import { kits } from "@erp/shared/format/quantity";
import React from "react";
import { formatDateTime } from "@erp/shared/format/dates";
import { usePagedRead } from "@erp/shared/reads/usePagedRead";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useTimeZone } from "@erp/shared/session/PlantSession";
import { EntryArea } from "@erp/shared/ui/EntryArea";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import {
  productionPaths,
  recount,
  resolveCorrection,
  type Adjustment,
  type FinishedBalance,
  type ReceiptLine,
} from "../api";
import { lacking, pendingText } from "../domain/corrections";
import { ProductionError } from "./common";

/** Ajuste em kits e saldo projetado do produto depois da recontagem. */
export function recountPreview(receipts: ReceiptLine[], available: number, receipt: string, counted: string): string {
  const line = receipts.find((r) => receipt === r.id + "|" + r.revision);
  if (!line || !counted) return "";
  const delta = Number(counted) - line.effective;
  const projected = available + delta;
  return (
    "Ajuste de " +
    delta +
    " " +
    pluralOf(Math.abs(delta), "kit", "kits") +
    ". " +
    (projected < 0 ? lacking(-projected) + " para conciliar." : "Saldo projetado: " + projected + ".")
  );
}

/**
 * A correção que o servidor recusaria, dita antes de confirmar: a recontagem igual à vigente ou as conferências acima do
 * [lot] da OS. Os kits com terceiros, que também saem do lote, só o servidor conhece.
 */
export function recountRefusal(receipts: ReceiptLine[], lot: number, receipt: string, counted: string): string {
  const line = receipts.find((r) => receipt === r.id + "|" + r.revision);
  if (!line || !counted) return "";
  const delta = Number(counted) - line.effective;
  if (delta === 0) return "A quantidade recontada é igual à vigente desta conferência.";
  const total = receipts.reduce((sum, r) => sum + r.effective, 0) + delta;
  if (total <= lot) return "";
  return "A correção passa do lote da OS: as conferências somariam " + total + " de no máximo " + lot + " kits.";
}

/** Recontagem de uma conferência de kits. Saldo insuficiente abre divergência para conciliar. */
export function KitRecount({ orderId, refresh }: Readonly<{ orderId: string; refresh: () => void }>) {
  const api = useApi();
  const timeZone = useTimeZone();
  const lines = useRead<ReceiptLine[]>(api, productionPaths.receiptLines(orderId));
  const history = usePagedRead<Adjustment>(api, productionPaths.corrections + "?order=" + encodeURIComponent(orderId));
  const balance = useRead<FinishedBalance>(api, productionPaths.finishedReceipts(orderId));
  const reload = () => {
    lines.refresh();
    history.refresh();
    balance.refresh();
    refresh();
  };
  if (lines.value === "error" || history.items === "error" || balance.value === "error")
    return <ProductionError retry={reload} />;
  if (!lines.value || !history.items || !balance.value) return <p>Consultando conferências…</p>;
  const receipts = lines.value;
  const available = balance.value.stock;
  const lot = balance.value.received + balance.value.remaining + (balance.value.lost ?? 0);
  const refusal = (v: Record<string, string>) => recountRefusal(receipts, lot, v.receipt, v.counted);
  return (
    <details className="no-print">
      <summary>Corrigir conferência</summary>
      <EntryForm
        command={"production.recount:" + orderId}
        label="Confirmar correção"
        fields={[
          {
            name: "receipt",
            label: "Conferência original",
            options: receipts.map((l) => ({
              value: l.id + "|" + l.revision,
              label: [formatDateTime(l.receivedAt, timeZone), l.actor, kits(l.effective)].filter(Boolean).join(" · "),
            })),
          },
          { name: "counted", label: "Quantidade recontada", kind: "integer", min: "0" },
          { name: "reason", label: "Motivo da correção", maxLength: 500 },
        ]}
        preview={(v) => refusal(v) || recountPreview(receipts, available, v.receipt, v.counted)}
        capture={(v) => (refusal(v) ? null : v)}
        blocked={(v) => !!refusal(v)}
        submit={(key, v) => {
          const [receiptId, revision] = String(v.receipt).split("|");
          return recount(api, orderId, key, {
            receiptId,
            revision: Number(revision),
            counted: v.counted,
            reason: v.reason,
          });
        }}
        done={reload}
      />
      <ul>
        {history.items.map((a) => (
          <li key={a.id}>
            {a.prior} → {a.counted} · {a.reason} ·{" "}
            <time dateTime={a.createdAt}>{formatDateTime(a.createdAt, timeZone)}</time> · {a.actor}
            {a.state === "pending" ? <strong> Divergência aberta</strong> : " · Aplicada"}
            {a.state === "pending" && <p>{pendingText(a)}</p>}
            <EntryArea open={a.state === "pending"}>
              <EntryForm
                command={"production.resolve:" + orderId + ":" + a.id}
                label="Conciliar divergência"
                fields={[{ name: "reason", label: "Movimento que regularizou o saldo", maxLength: 500 }]}
                submit={(_, body) => resolveCorrection(api, orderId, a.id, body)}
                done={reload}
              />
            </EntryArea>
          </li>
        ))}
      </ul>
      {history.nav}
    </details>
  );
}
