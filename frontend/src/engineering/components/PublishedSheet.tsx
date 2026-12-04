import React from "react";
import type { Snapshot } from "../domain/sheet";
import { LaserPlanner } from "./LaserPlanner";

export function PublishedSheet({ view }: Readonly<{ view: Snapshot }>) {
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
        {view.sheet.pieces.map((p, i) => (
          <li key={p.partId}>
            {view.parts[i].value.name} · {p.quantity} por kit · {p.steps.join(" → ")}
          </li>
        ))}
        {view.sheet.materials.map((m, i) => (
          <li key={m.materialId}>
            {view.materials[i].material.value.name} · {m.quantity} {view.materials[i].unit.value.code}
          </li>
        ))}
      </ul>
      <LaserPlanner pieces={view.sheet.pieces.map((p, i) => ({ ...p, name: view.parts[i].value.name }))} />
    </article>
  );
}
