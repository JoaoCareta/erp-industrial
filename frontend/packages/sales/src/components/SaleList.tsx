import React from "react";
import { formatDate } from "@erp/shared/format/dates";
import { money } from "@erp/shared/format/money";
import { displayInteger } from "@erp/shared/format/quantity";
import { DataTable } from "@erp/shared/ui/DataTable";
import type { Sale } from "../api";
import { saleStatus } from "../domain/shipping";

const optionalMoney = (value: string | null) => (value == null ? "—" : money(value));

type ListProps = {
  sales: Sale[];
  names: Map<string, string>;
  selected?: string;
  select: (id: string) => void;
  /** O filtro em vigor: sem venda, a lista diz se o filtro não achou nada ou se não há venda. */
  searched: string;
  clear: () => void;
  /** O filtro recusado já diz o motivo junto dele. */
  refused: boolean;
};

/** A página do histórico: a data abre a venda, e a cancelada sai em cinza e riscada. */
export function SaleList({ sales, names, selected, select, searched, clear, refused }: Readonly<ListProps>) {
  if (!sales.length && refused) return null;
  if (!sales.length)
    return (
      <div className="row">
        <p>{searched ? "Nenhuma venda encontrada." : "Nenhuma venda registrada."}</p>
        {searched && (
          <button type="button" onClick={clear}>
            Limpar filtro
          </button>
        )}
      </div>
    );
  // Quem não vê os valores não ganha colunas vazias.
  const prices = sales.some((s) => s.total != null);
  return (
    <div className="sale-history">
      <DataTable
        label="Histórico de vendas"
        columns={[
          "Data",
          { label: "Produto", text: true },
          { label: "Canal", text: true },
          "Quantidade",
          ...(prices ? ["Preço unitário", "Total"] : []),
          { label: "Situação", text: true },
        ]}
        rows={sales.map((s) => {
          const product = names.get(s.productId);
          return {
            id: s.id,
            voided: s.status === "cancelled",
            cells: [
              <button
                key="open"
                type="button"
                aria-pressed={s.id === selected}
                aria-label={["Abrir venda de " + formatDate(s.date), product, s.channel].join(", ")}
                onClick={() => select(s.id)}
              >
                {formatDate(s.date)}
              </button>,
              product,
              s.channel,
              displayInteger(s.quantity),
              ...(prices ? [optionalMoney(s.unitPrice), optionalMoney(s.total)] : []),
              saleStatus(s),
            ],
          };
        })}
      />
    </div>
  );
}
