import { kits } from "@erp/shared/format/quantity";
import React, { useState } from "react";
import { formatDate } from "@erp/shared/format/dates";
import { money } from "@erp/shared/format/money";
import { useDebounced, usePagedRead } from "@erp/shared/reads/usePagedRead";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { ReadError } from "@erp/shared/ui/ReadError";
import { registerOpening, salesPaths, type FinishedProduct, type Sale, type SaleStatus } from "../api";
import { OpeningCorrection } from "./OpeningCorrection";
import { RegisterSale, type DraftProps } from "./RegisterSale";
import { SaleOperations } from "./SaleOperations";
import { useSalesAccess } from "./useSalesAccess";
import "../sales.css";

const statuses: Record<SaleStatus, string> = {
  confirmed: "Confirmada",
  shipped: "Expedida",
  cancelled: "Cancelada",
  legacy: "Venda histórica",
};
const columns = [
  "Produto",
  "Inicial",
  "Produzido líquido",
  "Expedido",
  "Devolvido aproveitável",
  "Físico",
  "Reservado à venda",
  "Disponível",
];

function FinishedStock({ products }: Readonly<{ products: FinishedProduct[] }>) {
  return (
    <div className="industrial-table">
      <table>
        <caption>Estoque de acabados</caption>
        <thead>
          <tr>
            {columns.map((h) => (
              <th key={h}>{h}</th>
            ))}
          </tr>
        </thead>
        <tbody>
          {products.map(({ productId, name, balance: b }) => (
            <tr key={productId}>
              <th>{name}</th>
              {[b.opening, b.produced, b.sold, b.returned, b.physical, b.reserved, b.available].map((n, i) => (
                <td key={columns[i + 1]}>{n}</td>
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
            submit={(id, v) => registerOpening(api, id, String(v.productId), v.quantity)}
            done={refresh}
          />
        </details>
      )}
      {canCorrectOpening && <OpeningCorrection options={options} refresh={refresh} />}
    </>
  );
}

/** `10 × R$ 5,00 = R$ 50,00` com o preço à vista; sem ele, `1 kit` ou `10 kits`. */
const amount = (s: Sale) =>
  s.unitPrice != null && s.total != null
    ? s.quantity + " × " + money(s.unitPrice) + " = " + money(s.total)
    : kits(s.quantity);

function SaleDetail({ sale, name }: Readonly<{ sale: Sale; name?: string }>) {
  return (
    <>
      <h2>
        {name} · {statuses[sale.status]}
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
  const products = useRead<FinishedProduct[]>(api, salesPaths.products);
  const [query, setQuery] = useState("");
  const sales = usePagedRead<Sale>(api, salesPaths.sales(useDebounced(query.trim())));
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
  return (
    <>
      <FinishedStock products={products.value} />
      <SaleForms
        products={products.value}
        refresh={refresh}
        initialDraft={initialDraft}
        onDraftConsumed={onDraftConsumed}
      />
      <h2>Histórico de vendas</h2>
      <label>
        Filtrar por produto, canal ou data <input value={query} onChange={(e) => setQuery(e.target.value)} />
      </label>
      <ul>
        {sales.items.map((s) => (
          <li key={s.id}>
            <button
              type="button"
              className={s.status === "cancelled" ? "sale-cancelled" : undefined}
              aria-pressed={s.id === selected}
              onClick={() => setSelected(s.id)}
            >
              <span>
                {formatDate(s.date)} · {names.get(s.productId)} · {s.channel} · {amount(s)}
              </span>
              {s.status === "cancelled" && " · " + statuses.cancelled}
            </button>
          </li>
        ))}
      </ul>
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
    </>
  );
}
