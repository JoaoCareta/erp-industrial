import React, { type ReactNode } from "react";
import { itemAt } from "@erp/shared/domain/itemAt";
import type { Column } from "../domain/statement";

/**
 * O cabeçalho de cima: a coluna solta ocupa as duas linhas, e o grupo (Peças, Produtos) abre por cima das colunas dele.
 */
function TopHeader({ columns }: Readonly<{ columns: Column[] }>) {
  return (
    <tr>
      {columns.map(({ label, group, text }, i) => {
        if (!group)
          return (
            <th scope="col" rowSpan={2} key={label} data-text={text}>
              {label}
            </th>
          );
        if (columns[i - 1]?.group === group) return null;
        return (
          <th scope="colgroup" colSpan={columns.filter((c) => c.group === group).length} key={group}>
            {group}
          </th>
        );
      })}
    </tr>
  );
}

function Cells({ columns, cells }: Readonly<{ columns: Column[]; cells: ReactNode[] }>) {
  return cells.map((cell, i) => {
    const { label, narrow = label, text } = itemAt(columns, i);
    return (
      <td key={narrow} data-label={narrow} data-text={text}>
        {cell}
      </td>
    );
  });
}

type Props = { label: string; columns: Column[]; rows: { id: string; cells: ReactNode[] }[]; total: ReactNode[] };

/** Tabela com as peças e os produtos em grupos separados e o total no pé; em tela estreita, vira lista rotulada. */
export function StatementTable({ label, columns, rows, total }: Readonly<Props>) {
  return (
    <div className="shift-table-scroll">
      <table className="shift-table" aria-label={label}>
        <thead>
          <TopHeader columns={columns} />
          <tr>
            {columns
              .filter((c) => c.group)
              .map((c) => (
                <th scope="col" key={c.narrow}>
                  {c.label}
                </th>
              ))}
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <tr key={row.id}>
              <Cells columns={columns} cells={row.cells} />
            </tr>
          ))}
        </tbody>
        <tfoot>
          <tr>
            <Cells columns={columns} cells={total} />
          </tr>
        </tfoot>
      </table>
    </div>
  );
}
