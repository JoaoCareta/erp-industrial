import React from "react";
import type { BalanceRow } from "../domain/balances";

/** O botão que abre o item: ao voltar do detalhe, o foco volta a ele. */
export const openerId = (id: string) => "stock-open-" + id;

type Props = { label: string; rows: BalanceRow[]; select: (id: string) => void };

/** Os saldos de todos os itens da aba; o nome abre o detalhe do item, no lugar da tabela. */
export function BalanceTable({ label, rows, select }: Readonly<Props>) {
  return (
    <div className="shift-table-scroll stock-list">
      <table className="shift-table" aria-label="Saldos">
        <thead>
          <tr>
            <th scope="col">{label}</th>
            {rows[0]?.cells.map((cell) => (
              <th scope="col" key={cell.label}>
                {cell.label}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <tr key={row.key}>
              <td data-label={label}>
                <div className="stock-item">
                  <span>{row.code}</span>
                  <button
                    type="button"
                    id={row.key === row.id ? openerId(row.id) : undefined}
                    aria-label={"Ver " + row.title}
                    onClick={() => select(row.id)}
                  >
                    {row.title}
                  </button>
                </div>
              </td>
              {row.cells.map((cell) => (
                <td key={cell.label} data-label={cell.label} className={cell.short ? "is-short" : undefined}>
                  {cell.text}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
