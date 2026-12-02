import React, { useState } from "react";
import { money } from "../../shared/format/money";
import { useRead } from "../../shared/reads/useRead";
import { useApi, usePermission } from "../../shared/session/PlantSession";
import { EntryForm } from "../../shared/ui/EntryForm";
import { ReadError } from "../../shared/ui/ReadError";
import { registerOpening, registerSale, salesPaths, type FinishedProduct, type Sale, type SaleStatus } from "../api";
import { SaleOperations } from "./SaleOperations";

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

function FinishedStock({ products }: { products: FinishedProduct[] }) {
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
                <td key={i}>{n}</td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function SaleForms({ products, refresh }: { products: FinishedProduct[]; refresh: () => void }) {
  const api = useApi();
  const canSell = usePermission("sales.write");
  const canOpen = usePermission("stock.write");
  const options = products.map((p) => ({ value: p.productId, label: p.name }));
  return (
    <>
      {canSell && (
        <EntryForm
          command="sales.sale"
          label="Registrar venda"
          fields={[
            { name: "productId", label: "Produto", options },
            { name: "date", label: "Data", kind: "date" },
            { name: "channel", label: "Canal", maxLength: 120 },
            { name: "quantity", label: "Quantidade", kind: "integer", min: "1" },
            { name: "unitPrice", label: "Preço unitário (R$)", kind: "decimal", min: "0" },
          ]}
          submit={(id, v) => registerSale(api, id, v)}
          done={refresh}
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
    </>
  );
}

/** Estoque de acabados, vendas e operações da venda selecionada. */
export function SalesPage({ saleId, dispatchId }: { saleId?: string; dispatchId?: string }) {
  const api = useApi();
  const products = useRead<FinishedProduct[]>(api, salesPaths.products);
  const sales = useRead<Sale[]>(api, salesPaths.sales);
  const [query, filter] = useState("");
  const [selected, select] = useState(saleId);
  const refresh = () => {
    products.refresh();
    sales.refresh();
  };
  if (products.value === "error" || sales.value === "error") return <ReadError retry={refresh} />;
  if (!products.value || !sales.value) return <p>Consultando vendas…</p>;
  const names = new Map(products.value.map((p) => [p.productId, p.name]));
  const detail = sales.value.find((s) => s.id === selected);
  const needle = query.toLocaleLowerCase();
  return (
    <>
      <FinishedStock products={products.value} />
      <SaleForms products={products.value} refresh={refresh} />
      <h2>Histórico de vendas</h2>
      <label>
        Filtrar por produto, canal ou data
        <input value={query} onChange={(e) => filter(e.target.value)} />
      </label>
      <ul>
        {sales.value
          .filter((s) => [names.get(s.productId), s.date, s.channel].join(" ").toLocaleLowerCase().includes(needle))
          .map((s) => (
            <li key={s.id}>
              <button type="button" aria-pressed={s.id === selected} onClick={() => select(s.id)}>
                {s.date} · {names.get(s.productId)} · {s.channel} · {s.quantity} × {money(s.unitPrice)} ={" "}
                {money(s.total)}
              </button>
            </li>
          ))}
      </ul>
      {detail && (
        <section aria-label="Venda selecionada">
          <h2>
            {names.get(detail.productId)} · {statuses[detail.status]}
          </h2>
          <p>
            {detail.channel} · {detail.date} · {detail.quantity} kits · {money(detail.total)}
          </p>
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
