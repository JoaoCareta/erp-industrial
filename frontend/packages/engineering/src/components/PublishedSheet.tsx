import React from "react";
import {
  frozenPart,
  materialTotals,
  normalizeSteps,
  pieceRoute,
  stepName,
  type Snapshot,
  type StoredStep,
} from "../domain/sheet";
import { CyclePlanner } from "./CyclePlanner";

const route = (steps: StoredStep[]) => steps.map(stepName).join(" → ");
const quantity = new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 6 });

/**
 * A versão publicada: cada peça pelo roteiro da ficha dela congelada na versão ou, no formato antigo, pelo da linha; o
 * consumo previsto por kit (produto e etapas somados) e o roteiro do produto.
 */
export function PublishedSheet({ view }: Readonly<{ view: Snapshot }>) {
  const productSteps = view.sheet.productSteps ?? [];
  const pieces = view.sheet.pieces.map((p, i) => ({ ...pieceRoute(view, p), name: view.parts[i].value.name }));
  // O roteiro do produto conta kits. Só as etapas com tempo entram: o bloco do laser é das peças.
  const timed = normalizeSteps(productSteps, undefined, []).filter((s) => s.parameters?.some((p) => p.kind === "time"));
  const kit = { name: view.product.value.name, quantity: 1, steps: timed };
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
              {pieces[i].name} · {p.quantity} por kit · {route(pieces[i].steps)}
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
      {productSteps.length > 0 && <p>Roteiro do produto · {route(productSteps)}</p>}
      <CyclePlanner pieces={[...pieces, kit]} />
    </article>
  );
}
