import React, { useState } from "react";
import { ApiError, refusalDetail, unansweredText } from "@erp/shared/api/http";
import { formatDate } from "@erp/shared/format/dates";
import { money } from "@erp/shared/format/money";
import { displayQuantity } from "@erp/shared/format/quantity";
import { useApi, useAllowed } from "@erp/shared/session/PlantSession";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";
import { ReadError } from "@erp/shared/ui/ReadError";
import type { usePagedRead } from "@erp/shared/reads/usePagedRead";
import { DataTable, type TableColumn } from "@erp/shared/ui/DataTable";
import { useLastAction } from "@erp/shared/ui/EntryArea";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { reversePurchase, type Purchase, type PurchaseMaterial } from "../api";

const useCanWrite = () => useAllowed("purchases.write.unit", "purchases.write");

type Outcome = { text: string; refusal: boolean } | null;

/** O estorno de uma compra: repetir o envio não estorna duas vezes, por isso a resposta perdida só pede outra tentativa. */
function useReversal(done: () => void) {
  const api = useApi();
  const action = useLastAction();
  const [outcome, setOutcome] = useState<Outcome>(null);
  const [busy, setBusy] = useState(false);
  const say = (text: string, refusal: boolean) => {
    setOutcome({ text, refusal });
    action.claim(text);
  };
  async function reverse(p: Purchase) {
    setBusy(true);
    setOutcome(null);
    try {
      await reversePurchase(api, p.id);
      say("Compra de " + p.supplier + " estornada.", false);
    } catch (e) {
      const refused = e instanceof ApiError && e.refused;
      say(
        refused
          ? "Estorno recusado. " + refusalDetail(e, "Confira o saldo e a permissão.")
          : unansweredText(e, "O estorno não foi confirmado. Tente de novo."),
        true,
      );
    } finally {
      setBusy(false);
      done();
    }
  }
  return { reverse, busy, outcome: action.shown ? outcome : null };
}

/** A lista pode ser comprida: a resposta do estorno aparece no alto dela, e a tela vai até lá. */
const intoView = (line: HTMLElement | null) => line?.scrollIntoView({ block: "nearest" });

/** Quem não vê os valores ou os nomes não ganha colunas vazias. */
const columnsOf = (prices: boolean, people: boolean): TableColumn[] => [
  "Data",
  { label: "Fornecedor", text: true },
  { label: "Material", text: true },
  "Quantidade",
  ...(prices ? ["Preço por unidade", "Total"] : []),
  ...(people ? [{ label: "Registrada por", text: true } as const] : []),
  { label: "Situação", text: true },
];

const optionalMoney = (value?: string | null) => (value == null ? "—" : money(value));

function State({ reversed, reverse, busy }: Readonly<{ reversed: boolean; reverse?: () => void; busy: boolean }>) {
  if (reversed) return <span className="status-tag">Estornada</span>;
  if (!reverse) return "Válida";
  return (
    <button type="button" className="danger purchase-reverse" disabled={busy} onClick={reverse}>
      Estornar
    </button>
  );
}

/** Por que não há compra na lista: o link, o filtro ou a fábrica que ainda não comprou nada (Dia na fábrica, R1-05). */
function emptyText(selected: boolean, searched: boolean, canWrite: boolean) {
  if (selected) return "Compra não encontrada.";
  if (searched) return "Nenhuma compra encontrada.";
  return "Nenhuma compra registrada." + (canWrite ? " A primeira entra pelo formulário acima." : "");
}

/** [clear] limpa os filtros: só há o que limpar quando algum está preenchido. */
function Empty({ selected, clear }: Readonly<{ selected: boolean; clear?: () => void }>) {
  const canWrite = useCanWrite();
  return (
    <div className="row">
      <p>{emptyText(selected, clear !== undefined, canWrite)}</p>
      {clear && (
        <button type="button" onClick={clear}>
          Limpar filtros
        </button>
      )}
    </div>
  );
}

type HistoryProps = {
  list: ReturnType<typeof usePagedRead<Purchase>>;
  /** A lista tem só a compra aberta por um link. */
  selected: boolean;
  clear?: () => void;
  materials: PurchaseMaterial[];
  done: () => void;
};

/** As compras da página, com o estorno na própria linha, depois de confirmar o que ele desfaz. */
export function History({ list, selected, clear, materials, done }: Readonly<HistoryProps>) {
  const canWrite = useCanWrite();
  const [asked, setAsked] = useState<Purchase | null>(null);
  const { reverse, busy, outcome } = useReversal(done);
  if (list.items === "error")
    return <ReadError message="Não foi possível carregar o histórico de compras." retry={list.reload} />;
  const purchases = list.items ?? [];
  const prices = purchases.some((p) => p.amount != null);
  const people = purchases.some((p) => p.actorName);
  const materialOf = (p: Purchase) => materials.find((m) => m.id === p.materialId);
  const quantityOf = (p: Purchase) => displayQuantity(p.quantity, materialOf(p)?.unitCode ?? "");
  return (
    <>
      {outcome && (
        <div ref={intoView}>
          <StatusLine refusal={outcome.refusal}>{outcome.text}</StatusLine>
        </div>
      )}
      {/* O filtro recusado não rodou: só o motivo aparece, junto dos filtros. */}
      {!purchases.length && list.refusal === null && <Empty selected={selected} clear={clear} />}
      {purchases.length > 0 && (
        <DataTable
          label="Histórico de compras"
          columns={columnsOf(prices, people)}
          rows={purchases.map((p) => ({
            id: p.id,
            voided: p.reversed,
            cells: [
              formatDate(p.date),
              p.supplier,
              materialOf(p)?.name,
              quantityOf(p),
              ...(prices ? [optionalMoney(p.unitPrice), optionalMoney(p.amount)] : []),
              ...(people ? [p.actorName ?? "—"] : []),
              <State
                key="state"
                reversed={p.reversed}
                busy={busy}
                reverse={canWrite ? () => setAsked(p) : undefined}
              />,
            ],
          }))}
        />
      )}
      {asked && (
        <ConfirmDialog
          title="Estornar compra?"
          confirm="Estornar compra"
          cancel="Manter compra"
          danger
          onConfirm={() => void reverse(asked)}
          close={() => setAsked(null)}
        >
          {asked.supplier}, {formatDate(asked.date)}. Estornar tira {quantityOf(asked)} de {materialOf(asked)?.name} do
          estoque{asked.amount != null && <> e {money(asked.amount)} das compras</>}.
        </ConfirmDialog>
      )}
    </>
  );
}
