import React from "react";
import { displayInteger } from "@erp/shared/format/quantity";
import { fromFree, type Capacity, type Held } from "../domain/assembly";

function Comparison({ before, after }: Readonly<{ before: number; after: number | null }>) {
  return (
    <span className="piece-comparison">
      <span>{displayInteger(before)}</span>
      {after !== null && (
        <>
          <span aria-hidden="true">→</span>
          <span>
            <span className="sr-only">após separar </span>
            {displayInteger(after)}
          </span>
        </>
      )}
    </span>
  );
}

/**
 * Saldos reservados e livres por componente, com o efeito da separação simulada: só as livres que ela tira mudam (R2-06).
 * [simulated] são os kits que a separação de fato faria: zero quando falta peça (terceiro dia, T2-03).
 */
export function ComponentTable({
  capacity,
  simulated,
  held,
}: Readonly<{ capacity: Capacity; simulated: number; held?: Held }>) {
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
                Físico {displayInteger(p.ready)} · {displayInteger(p.perKit)}{" "}
                {capacity.bundle ? "por unidade" : "por kit"}
              </small>
            </th>
            <td data-label="Reservadas">
              <Comparison before={p.reserved} after={changes ? p.reserved + fromFree(p, simulated, held) : null} />
            </td>
            <td data-label="Livres">
              <Comparison before={p.free} after={changes ? p.free - fromFree(p, simulated, held) : null} />
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
