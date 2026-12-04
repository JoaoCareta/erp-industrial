import React from "react";
import type { Capacity } from "../domain/assembly";

function Comparison({ before, after }: Readonly<{ before: number; after: number | null }>) {
  return (
    <span className="piece-comparison">
      <span>{before}</span>
      {after !== null && (
        <>
          <span aria-hidden="true">→</span>
          <span>
            <span className="sr-only">após separar </span>
            {after}
          </span>
        </>
      )}
    </span>
  );
}

/** Saldos reservados e livres por componente, com o efeito da separação simulada. */
export function ComponentTable({ capacity, simulated }: Readonly<{ capacity: Capacity; simulated: number }>) {
  const changes = simulated > 0;
  return (
    <table className="component-table">
      <thead>
        <tr>
          <th scope="col">Componente</th>
          <th scope="col">Reservadas</th>
          <th scope="col">Livres</th>
        </tr>
      </thead>
      <tbody>
        {capacity.parts.map((p) => (
          <tr key={p.partId}>
            <th scope="row">
              {p.name}
              <small>
                Físico {p.ready} · {p.perKit} por kit
              </small>
            </th>
            <td data-label="Reservadas">
              <Comparison before={p.reserved} after={changes ? p.reserved + simulated * p.perKit : null} />
            </td>
            <td data-label="Livres">
              <Comparison before={p.free} after={changes ? p.free - simulated * p.perKit : null} />
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
