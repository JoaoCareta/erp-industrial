import React, { type ReactNode } from "react";
import { itemAt } from "../domain/itemAt";
import { useRowMotion } from "./useRowMotion";

/** [voided]: o registro estornado ou cancelado, em cinza e riscado. */
export type TableRow = { id: string; cells: ReactNode[]; voided?: boolean };
/** Um nome só: a primeira coluna é texto e as demais, números (à direita). [text]: outra coluna de texto, à esquerda. */
export type TableColumn = string | { label: string; text: true };

const labelOf = (column: TableColumn) => (typeof column === "string" ? column : column.label);
const textual = (column: TableColumn) => (typeof column === "string" ? undefined : true);

/** Tabela que vira lista rotulada em telas estreitas (`data-label`). [label]: o nome dela para o leitor de tela. */
export function DataTable({
  columns,
  rows,
  label,
}: Readonly<{ columns: readonly TableColumn[]; rows: TableRow[]; label?: string }>) {
  const body = useRowMotion(rows);
  return (
    <div className="shift-table-scroll">
      <table className="shift-table" aria-label={label}>
        <thead>
          <tr>
            {columns.map((column) => (
              <th scope="col" key={labelOf(column)} data-text={textual(column)}>
                {labelOf(column)}
              </th>
            ))}
          </tr>
        </thead>
        <tbody ref={body}>
          {rows.map((row) => (
            <tr key={row.id} data-void={row.voided || undefined}>
              {row.cells.map((cell, i) => {
                const column = itemAt(columns, i);
                return (
                  <td key={labelOf(column)} data-label={labelOf(column)} data-text={textual(column)}>
                    {cell}
                  </td>
                );
              })}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
