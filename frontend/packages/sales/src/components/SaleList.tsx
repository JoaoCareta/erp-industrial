import React from "react";
import { formatDate } from "@erp/shared/format/dates";
import { money } from "@erp/shared/format/money";
import { kits } from "@erp/shared/format/quantity";
import type { Sale, SaleStatus } from "../api";

export const statuses: Record<SaleStatus, string> = {
  confirmed: "Confirmada",
  shipped: "Expedida",
  cancelled: "Cancelada",
  legacy: "Venda histórica",
};

/** `10 × R$ 5,00 = R$ 50,00` com o preço à vista; sem ele, `1 kit` ou `10 kits`. */
const amount = (s: Sale) =>
  s.unitPrice != null && s.total != null
    ? s.quantity + " × " + money(s.unitPrice) + " = " + money(s.total)
    : kits(s.quantity);

type ListProps = {
  sales: Sale[];
  names: Map<string, string>;
  selected?: string;
  select: (id: string) => void;
  /** O filtro em vigor: sem venda, a lista diz se o filtro não achou nada ou se não há venda. */
  searched: string;
  /** O filtro recusado já diz o motivo junto dele. */
  refused: boolean;
};

/** A página do histórico; a venda cancelada sai riscada e com a situação ao lado. */
export function SaleList({ sales, names, selected, select, searched, refused }: Readonly<ListProps>) {
  if (!sales.length)
    return refused ? null : <p>{searched ? "Nenhuma venda encontrada." : "Nenhuma venda registrada."}</p>;
  return (
    <ul>
      {sales.map((s) => (
        <li key={s.id}>
          <button
            type="button"
            className={s.status === "cancelled" ? "sale-cancelled" : undefined}
            aria-pressed={s.id === selected}
            onClick={() => select(s.id)}
          >
            <span>
              {formatDate(s.date)} · {names.get(s.productId)} · {s.channel} · {amount(s)}
            </span>
            {s.status === "cancelled" && " · " + statuses.cancelled}
          </button>
        </li>
      ))}
    </ul>
  );
}
