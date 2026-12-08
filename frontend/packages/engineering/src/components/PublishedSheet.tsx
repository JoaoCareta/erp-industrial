import React from "react";
import { frozenPart, pieceRoute, type Snapshot } from "../domain/sheet";
import { LaserPlanner } from "./LaserPlanner";

/** A versão publicada: cada peça pelo roteiro da ficha dela congelada na versão ou, no formato antigo, pelo da linha. */
export function PublishedSheet({ view }: Readonly<{ view: Snapshot }>) {
  const pieces = view.sheet.pieces.map((p, i) => ({ ...pieceRoute(view, p), name: view.parts[i].value.name }));
  return (
    <article className="published-sheet">
      <h3>
        {view.product.value.name} · V{view.version}
      </h3>
      {view.output && (
        <p>
          Intermediário produzido · {view.output.materialCode} · {view.output.materialName} ({view.output.unitCode})
        </p>
      )}
      <ul>
        {view.sheet.pieces.map((p, i) => {
          const frozen = frozenPart(view, p);
          return (
            <li key={p.partId}>
              {pieces[i].name} · {p.quantity} por kit · {pieces[i].steps.join(" → ")}
              {frozen && " · ficha da peça V" + frozen.version}
            </li>
          );
        })}
        {view.sheet.materials.map((m, i) => (
          <li key={m.materialId}>
            {view.materials[i].material.value.name} · {m.quantity} {view.materials[i].unit.value.code}
          </li>
        ))}
      </ul>
      <LaserPlanner pieces={pieces} />
    </article>
  );
}
