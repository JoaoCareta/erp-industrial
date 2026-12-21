import { kits } from "@erp/shared/format/quantity";
import React, { useState } from "react";
import { formatDate } from "@erp/shared/format/dates";
import { money } from "@erp/shared/format/money";
import { useDebounced, usePagedRead } from "@erp/shared/reads/usePagedRead";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { LastAction } from "@erp/shared/ui/EntryArea";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { ReadError } from "@erp/shared/ui/ReadError";
import { registerOpening, salesPaths, type FinishedProduct, type Sale } from "../api";
import { committedOpening, openingTaken } from "../domain/refusals";
import { OpeningCorrection } from "./OpeningCorrection";
import { RegisterSale, type DraftProps } from "./RegisterSale";
import { SaleList } from "./SaleList";
import { saleStatus } from "../domain/shipping";
import { SaleOperations } from "./SaleOperations";
import { useFinishedProducts } from "./useFinishedProducts";
import { useSalesAccess } from "./useSalesAccess";
import "../sales.css";

type Balance = FinishedProduct["balance"];
const columns: [string, (b: Balance) => number][] = [
  ["Inicial", (b) => b.opening],
  ["Produzido líquido", (b) => b.produced],
  ["Expedido", (b) => b.sold],
  ["Devolvido aproveitável", (b) => b.returned],
  ["Usados em kits", (b) => b.bundleUsed ?? 0],
  ["Físico", (b) => b.physical],
  ["Reservado à venda", (b) => b.reserved],
  ["Separados para kit", (b) => b.bundleSeparated ?? 0],
  ["Em disputa por recontagem", (b) => b.disputed],
  ["Disponível", (b) => b.available],
];
/** As colunas do kit de produtos (ADR 0028), que só aparecem quando algum produto foi separado ou usado em kit. */
const bundleColumns = new Set(["Usados em kits", "Separados para kit"]);

/**
 * O físico menos o reservado, os separados para kit e os kits em disputa por recontagem dá o disponível (Terceiro dia, T1-16).
 */
function FinishedStock({ products }: Readonly<{ products: FinishedProduct[] }>) {
  const bundled = products.some(({ balance: b }) => b.bundleUsed || b.bundleSeparated);
  const shown = columns.filter(([name]) => bundled || !bundleColumns.has(name));
  return (
    <div className="industrial-table">
      <table>
        <caption>Estoque de acabados</caption>
        <thead>
          <tr>
            <th>Produto</th>
            {shown.map(([name]) => (
              <th key={name}>{name}</th>
            ))}
          </tr>
        </thead>
        <tbody>
          {products.map(({ productId, name, balance }) => (
            <tr key={productId}>
              <th>{name}</th>
              {shown.map(([column, value]) => (
                <td key={column}>{value(balance)}</td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

type FormsProps = DraftProps & { products: FinishedProduct[]; refresh: () => void };

function SaleForms({ products, refresh, initialDraft, onDraftConsumed }: Readonly<FormsProps>) {
  const api = useApi();
  const { canSell, canOpen, canCorrectOpening } = useSalesAccess();
  const options = products.map((p) => ({ value: p.productId, label: p.name }));
  return (
    <>
      {canSell && (
        <RegisterSale
          products={options}
          availability={new Map(products.map((p) => [p.productId, p.balance]))}
          initialDraft={initialDraft}
          onDraftConsumed={onDraftConsumed}
          refresh={refresh}
        />
      )}
      {canOpen && (
        <details>
          <summary>Inventário inicial de acabados</summary>
          <EntryForm
            command="sales.opening"
            label="Registrar inventário"
            fields={[
              { name: "productId", label: "Produto do inventário", options },
              { name: "quantity", label: "Saldo inicial", kind: "integer", min: "0" },
            ]}
            check={openingTaken(new Map(products.map((p) => [p.productId, p.balance])))}
            submit={(id, v) => registerOpening(api, id, String(v.productId), v.quantity)}
            done={refresh}
          />
        </details>
      )}
      {canCorrectOpening && (
        <OpeningCorrection
          options={options}
          committed={new Map(products.map((p) => [p.productId, committedOpening(p.balance)]))}
          refresh={refresh}
        />
      )}
    </>
  );
}

function SaleDetail({ sale, name }: Readonly<{ sale: Sale; name?: string }>) {
  return (
    <>
      <h2>
        {name} · {saleStatus(sale)}
      </h2>
      <p>
        {sale.channel} · {formatDate(sale.date)} · {kits(sale.quantity)}
        {sale.total != null && " · " + money(sale.total)}
      </p>
      {sale.referencePrice != null && sale.unitPrice != null && (
        <p>
          Preço de referência por unidade {money(sale.referencePrice)} · Preço final por unidade {money(sale.unitPrice)}
        </p>
      )}
    </>
  );
}

type Props = DraftProps & { saleId?: string; dispatchId?: string };

/** Estoque de acabados, vendas e operações da venda selecionada. Um rascunho vindo de Custos preenche a venda. */
export function SalesPage({ saleId, dispatchId, initialDraft, onDraftConsumed }: Readonly<Props>) {
  const api = useApi();
  const products = useFinishedProducts();
  const [query, setQuery] = useState("");
  const searched = useDebounced(query.trim());
  const sales = usePagedRead<Sale>(api, salesPaths.sales(searched));
  const [selected, setSelected] = useState(saleId);
  // A venda aberta vem pelo id: um link do Painel pode apontar para fora da página consultada.
  const chosen = useRead<Sale>(api, selected ? salesPaths.sale(selected) : null);
  const refresh = () => {
    products.refresh();
    sales.refresh();
    chosen.refresh();
  };
  if (products.value === "error" || sales.items === "error") return <ReadError retry={refresh} />;
  if (!products.value || !sales.items) return <p>Consultando vendas…</p>;
  const names = new Map(products.value.map((p) => [p.productId, p.name]));
  const detail = chosen.value === "error" ? null : chosen.value;
  // As ações de Vendas são da mesma tela: só a confirmação da última fica, como em Terceiros (Dia na fábrica, R1-09).
  return (
    <LastAction>
      <FinishedStock products={products.value} />
      <SaleForms
        products={products.value}
        refresh={refresh}
        initialDraft={initialDraft}
        onDraftConsumed={onDraftConsumed}
      />
      <h2>Histórico de vendas</h2>
      <label>
        Filtrar por produto, canal ou data{" "}
        {/* A busca recusada fica marcada, junto do motivo (Dia na fábrica, R1-11). */}
        <input aria-invalid={sales.refusal !== null} value={query} onChange={(e) => setQuery(e.target.value)} />
      </label>
      <SaleList
        sales={sales.items}
        names={names}
        selected={selected}
        select={setSelected}
        searched={searched}
        refused={sales.refusal !== null}
      />
      {sales.nav}
      {detail && (
        <section aria-label="Venda selecionada">
          <SaleDetail sale={detail} name={names.get(detail.productId)} />
          {detail.status === "legacy" ? (
            <p>Saída física registrada no histórico. A data de expedição não foi informada.</p>
          ) : (
            <SaleOperations
              key={detail.id}
              sale={detail}
              dispatchId={detail.id === saleId ? dispatchId : undefined}
              refresh={refresh}
            />
          )}
        </section>
      )}
    </LastAction>
  );
}
