import React from "react";
import {
  frozenPart,
  materialTotals,
  normalizeSteps,
  pieceSteps,
  stepName,
  type Snapshot,
  type StoredStep,
} from "../domain/sheet";
import { CyclePlanner } from "./CyclePlanner";

const route = (steps: StoredStep[]) => steps.map(stepName).join(" → ");
const quantity = new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 6 });

/**
 * A versão publicada: cada peça pelo roteiro da ficha dela congelada na versão ou, no formato antigo, pelo da linha; o
 * consumo previsto por kit (produto e etapas somados) e o roteiro do produto. Na ficha do kit de produtos (ADR 0028), os
 * produtos por unidade no lugar das peças e o roteiro do kit.
 */
export function PublishedSheet({ view }: Readonly<{ view: Snapshot }>) {
  const productSteps = view.sheet.productSteps ?? [];
  const pieces = view.sheet.pieces.map((p, i) => ({
    name: view.parts[i].value.name,
    quantity: p.quantity,
    steps: pieceSteps(view, p),
  }));
  // O roteiro do produto conta kits.
  const kit = { name: view.product.value.name, quantity: 1, steps: normalizeSteps(productSteps, undefined, []) };
  const bundled = view.sheet.bundleLines ?? [];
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
        {bundled.map((line, i) => (
          <li key={line.productId}>
            {view.bundled?.[i]?.value.name} · {line.quantity} por unidade
          </li>
        ))}
        {view.sheet.pieces.map((p, i) => {
          const frozen = frozenPart(view, p);
          return (
            <li key={p.partId}>
              {pieces[i].name} · {p.quantity} por unidade · {route(pieces[i].steps)}
              {frozen && " · ficha da peça V" + frozen.version}
            </li>
          );
        })}
        {materialTotals(view.sheet).map((m, i) => (
          <li key={m.materialId}>
            {view.materials[i].material.value.name} · {quantity.format(m.quantity)} {view.materials[i].unit.value.code}
          </li>
        ))}
      </ul>
      {productSteps.length > 0 && (
        <p>
          {bundled.length ? "Roteiro do kit" : "Roteiro do produto"} · {route(productSteps)}
        </p>
      )}
      <CyclePlanner pieces={[...pieces, kit]} />
    </article>
  );
}
