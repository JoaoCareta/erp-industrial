import React, { useState } from "react";
import { useDebounced, usePagedRead } from "@erp/shared/reads/usePagedRead";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { LastAction } from "@erp/shared/ui/EntryArea";
import { ReadError } from "@erp/shared/ui/ReadError";
import { Loading } from "@erp/shared/ui/Loading";
import { salesPaths, type Sale } from "../api";
import { FinishedStock } from "./FinishedStock";
import { RegisterSale, type DraftProps } from "./RegisterSale";
import { SaleDetail } from "./SaleDetail";
import { SaleList } from "./SaleList";
import { useFinishedProducts } from "./useFinishedProducts";
import { useSalesAccess } from "./useSalesAccess";
import "../sales.css";

type Props = DraftProps & { saleId?: string; dispatchId?: string };

/** Registro da venda, estoque de acabados, histórico e a venda aberta. Um rascunho vindo de Custos preenche a venda. */
export function SalesPage({ saleId, dispatchId, initialDraft, onDraftConsumed }: Readonly<Props>) {
  const api = useApi();
  const { canSell } = useSalesAccess();
  const products = useFinishedProducts();
  const [query, setQuery] = useState("");
  const searched = useDebounced(query.trim());
  const sales = usePagedRead<Sale>(api, salesPaths.sales(searched));
  const [selected, setSelected] = useState({ id: saleId, opened: 0 });
  // A venda aberta vem pelo id: um link do Painel pode apontar para fora da página consultada.
  const chosen = useRead<Sale>(api, selected.id ? salesPaths.sale(selected.id) : null);
  const refresh = () => {
    products.refresh();
    sales.refresh();
    chosen.refresh();
  };
  if (products.value === "error")
    return <ReadError message="Não foi possível carregar o estoque de acabados." retry={products.reload} />;
  if (!products.value || !sales.items) return <Loading>Consultando vendas…</Loading>;
  const names = new Map(products.value.map((p) => [p.productId, p.name]));
  // As ações de Vendas são da mesma tela: só a confirmação da última fica, como em Terceiros (Dia na fábrica, R1-09).
  return (
    <LastAction>
      {canSell && (
        <RegisterSale
          products={products.value.map((p) => ({ value: p.productId, label: p.name }))}
          availability={new Map(products.value.map((p) => [p.productId, p.balance]))}
          initialDraft={initialDraft}
          onDraftConsumed={onDraftConsumed}
          refresh={refresh}
        />
      )}
      <FinishedStock products={products.value} />
      <h2>Histórico de vendas</h2>
      <label>
        Filtrar por produto, canal ou data{" "}
        {/* A busca recusada fica marcada, junto do motivo (Dia na fábrica, R1-11). */}
        <input aria-invalid={sales.refusal !== null} value={query} onChange={(e) => setQuery(e.target.value)} />
      </label>
      {sales.items === "error" ? (
        <ReadError message="Não foi possível carregar o histórico de vendas." retry={sales.reload} />
      ) : (
        <SaleList
          sales={sales.items}
          names={names}
          selected={selected.id}
          select={(id) => setSelected(({ opened }) => ({ id, opened: opened + 1 }))}
          searched={searched}
          clear={() => setQuery("")}
          refused={sales.refusal !== null}
        />
      )}
      {sales.nav}
      <SaleDetail
        read={chosen}
        names={names}
        opened={selected.opened}
        dispatchOf={(id) => (id === saleId ? dispatchId : undefined)}
        refresh={refresh}
      />
    </LastAction>
  );
}
