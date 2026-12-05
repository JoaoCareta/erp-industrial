import React, { type ReactNode } from "react";

export type TableRow = { id: string; cells: ReactNode[] };

/** Tabela que vira lista rotulada em telas estreitas (`data-label`). */
export function DataTable({ columns, rows }: Readonly<{ columns: string[]; rows: TableRow[] }>) {
  return (
    <div className="shift-table-scroll">
      <table className="shift-table">
        <thead>
          <tr>
            {columns.map((label) => (
              <th scope="col" key={label}>
                {label}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <tr key={row.id}>
              {row.cells.map((cell, i) => (
                <td key={columns[i]} data-label={columns[i]}>
                  {cell}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
