import { pluralOf } from "@erp/shared/domain/plural";
import { textLimits } from "@erp/shared/domain/textLimits";
import { integerFormat, kits } from "@erp/shared/format/quantity";
import React from "react";
import { formatDateTime } from "@erp/shared/format/dates";
import { usePagedRead } from "@erp/shared/reads/usePagedRead";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useTimeZone } from "@erp/shared/session/PlantSession";
import { DataTable, type TableColumn } from "@erp/shared/ui/DataTable";
import { EntryArea } from "@erp/shared/ui/EntryArea";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { productionPaths, recount, resolveCorrection, type FinishedBalance, type ReceiptLine } from "../api";
import { lacking, pendingText, retained, type Correction } from "../domain/corrections";
import { ProductionError } from "./common";

/** A recontagem digitada: a conferência escolhida ("id|revisão") e o total contado. */
type Recounted = { receipt: string; counted: string };

/** A divergência aberta da conferência escolhida ([receipt], "id|revisão"), que a recontagem refeita substitui. */
export const openDivergence = (history: Correction[], receipt: string) =>
  history.find((a) => a.state === "pending" && receipt === a.receiptId + "|" + a.revision);

/**
 * Ajuste em unidades e saldo projetado do produto depois da recontagem. Com a divergência [open] da conferência, a recontagem a
 * substitui, e a retenção dela volta ao saldo antes; voltar ao número vigente só a fecha.
 */
export function recountPreview(
  receipts: ReceiptLine[],
  available: number,
  { receipt, counted }: Recounted,
  open?: Correction,
): string {
  const line = receipts.find((r) => receipt === r.id + "|" + r.revision);
  if (!line || !counted) return "";
  const delta = Number(counted) - line.effective;
  const replaced = open ? "a divergência aberta (" + open.prior + " → " + open.counted + ")" : "";
  if (open && delta === 0)
    return (
      "Fecha " +
      replaced +
      " sem mexer no saldo: a conferência segue com " +
      kits(line.effective) +
      ", e a retenção acaba."
    );
  const projected = available + (open ? retained(open) : 0) + delta;
  return (
    (open ? "Substitui " + replaced + ". " : "") +
    "Ajuste de " +
    delta +
    " " +
    pluralOf(Math.abs(delta), "unidade", "unidades") +
    ". " +
    (delta < 0 && projected < 0 ? lacking(-projected) + " para conciliar." : "Saldo projetado: " + projected + ".")
  );
}

/**
 * A correção que o servidor recusaria, dita antes de confirmar: a recontagem igual à vigente ou as conferências acima do
 * [lot] da OS ou do que ela terminou, as recebidas mais o "Por conferir" ([checkable]).
 */
export function recountRefusal(
  receipts: ReceiptLine[],
  { lot, checkable }: { lot: number; checkable: number },
  { receipt, counted }: Recounted,
  open?: Correction,
): string {
  const line = receipts.find((r) => receipt === r.id + "|" + r.revision);
  if (!line || !counted) return "";
  const delta = Number(counted) - line.effective;
  if (delta === 0 && !open) return "A quantidade recontada é igual à vigente desta conferência.";
  const checked = receipts.reduce((sum, r) => sum + r.effective, 0);
  const total = checked + delta;
  const sum = (most: number) => ": as conferências somariam " + total + " de no máximo " + kits(most) + ".";
  if (total > lot) return "A correção passa do lote da OS" + sum(lot);
  if (delta <= 0 || delta <= checkable) return "";
  const made = sum(checked + checkable);
  return "A correção passa do que a última etapa do roteiro terminou" + made + " Aponte antes a produção que falta.";
}

/** A situação da correção na tabela: a refeita leva o motivo da recontagem que a substituiu. */
function stateText({ state, resolution }: Correction) {
  if (state === "pending") return "Divergência aberta";
  return state === "replaced" ? "Refeita: " + resolution : "Aplicada";
}

const correctionColumns: TableColumn[] = [
  "Quando",
  { label: "Quem", text: true },
  "Conferência",
  { label: "Motivo", text: true },
  { label: "Situação", text: true },
];

/**
 * Recontagem de uma conferência de produtos acabados. Saldo insuficiente abre divergência para conciliar; enquanto ela está
 * aberta, a recontagem da mesma conferência a refaz.
 */
export function KitRecount({ orderId, refresh }: Readonly<{ orderId: string; refresh: () => void }>) {
  const api = useApi();
  const timeZone = useTimeZone();
  const lines = useRead<ReceiptLine[]>(api, productionPaths.receiptLines(orderId));
  const history = usePagedRead<Correction>(api, productionPaths.corrections + "?order=" + encodeURIComponent(orderId));
  const balance = useRead<FinishedBalance>(api, productionPaths.finishedReceipts(orderId));
  const reload = () => {
    lines.refresh();
    history.refresh();
    balance.refresh();
    refresh();
  };
  if (lines.value === "error" || history.items === "error" || balance.value === "error")
    return <ProductionError retry={reload} part="as conferências desta OS" />;
  if (!lines.value || !history.items || !balance.value) return <StatusLine>Consultando conferências…</StatusLine>;
  const receipts = lines.value;
  const available = balance.value.stock;
  const { received, remaining, lost, checkable } = balance.value;
  const limits = { lot: received + remaining + lost, checkable };
  const corrections = history.items;
  const open = (v: Record<string, string>) => openDivergence(corrections, v.receipt ?? "");
  const typed = ({ receipt = "", counted = "" }: Record<string, string>) => ({ receipt, counted });
  const refusal = (v: Record<string, string>) => recountRefusal(receipts, limits, typed(v), open(v));
  return (
    <details className="action-disclosure no-print">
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
              label: [l.receivedAt && formatDateTime(l.receivedAt, timeZone), l.actor, kits(l.effective)]
                .filter(Boolean)
                .join(" · "),
            })),
          },
          { name: "counted", label: "Quantidade recontada", kind: "integer", min: "0" },
          { name: "reason", label: "Motivo da correção", maxLength: textLimits.note },
        ]}
        preview={(v) => refusal(v) || recountPreview(receipts, available, typed(v), open(v))}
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
      {corrections.length > 0 && (
        <DataTable
          label="Correções da conferência"
          columns={correctionColumns}
          rows={corrections.map((a) => ({
            id: a.id,
            cells: [
              formatDateTime(a.createdAt, timeZone),
              a.actor,
              integerFormat.format(a.prior) + " → " + kits(a.counted),
              a.reason,
              stateText(a),
            ],
          }))}
        />
      )}
      {corrections.map((a) => (
        <EntryArea key={a.id} open={a.state === "pending"}>
          <p>{pendingText(a)}</p>
          <EntryForm
            command={"production.resolve:" + orderId + ":" + a.id}
            label="Conciliar divergência"
            fields={[{ name: "reason", label: "Movimento que regularizou o saldo", maxLength: textLimits.note }]}
            submit={(_, body) => resolveCorrection(api, orderId, a.id, body)}
            done={reload}
          />
        </EntryArea>
      ))}
      {history.nav}
    </details>
  );
}
