import React, { useState } from "react";
import { useRead } from "../../shared/reads/useRead";
import { useApi, useAllowed, usePermission } from "../../shared/session/PlantSession";
import { ReadError } from "../../shared/ui/ReadError";
import { planningPaths } from "../api";
import type { Capacity, PublishedSheet } from "../domain/assembly";
import { AssemblySeparation } from "./AssemblySeparation";
import { PieceMovements, PieceMovementForm } from "./PieceMovements";
import { ReplenishmentSimulator } from "./ReplenishmentSimulator";
import { WeeklyReplenishment } from "./WeeklyReplenishment";

type Props = { sheet?: { productId: string; version: number } };

function SheetPicker({ selection, select }: { selection: string; select: (value: string) => void }) {
  const api = useApi();
  const products = useRead<PublishedSheet[]>(api, planningPaths.products);
  if (products.value === "error") return <ReadError retry={products.reload} />;
  return (
    <label>
      Ficha publicada
      <select value={selection} onChange={(e) => select(e.target.value)}>
        <option value="">Selecione</option>
        {products.value?.map((p) => (
          <option key={p.productId + p.version} value={p.productId + "|" + p.version}>
            {p.name} · V{p.version}
          </option>
        ))}
      </select>
    </label>
  );
}

const partsOf = (value: Capacity | "error" | null | undefined) =>
  value && value !== "error" ? value.parts : undefined;

/** Planejamento da montagem: capacidade por ficha, movimentos de peças e reposição de material. */
export function PlanningPage({ sheet }: Props) {
  const api = useApi();
  const canWrite = usePermission("planning.write");
  const canStock = useAllowed("stock.unit", "stock.read");
  const [selection, select] = useState(sheet ? sheet.productId + "|" + sheet.version : "");
  const [generation, update] = useState(0);
  const [product, version] = selection.split("|");
  const capacity = useRead<Capacity>(api, selection ? planningPaths.capacity(product, version) : null, generation);
  const [movesRevision, refreshMoves] = useState(0);
  const reload = () => {
    update((n) => n + 1);
    refreshMoves((n) => n + 1);
  };
  const available = capacity.value && capacity.value !== "error" ? capacity.value : null;
  return (
    <>
      <SheetPicker selection={selection} select={select} />
      {capacity.value === "error" && <ReadError retry={capacity.reload} />}
      {selection && !capacity.value && <p role="status">Consultando componentes da ficha…</p>}
      {selection && available && (
        <>
          <AssemblySeparation
            key={selection}
            productId={product}
            version={version}
            capacity={available}
            refresh={reload}
          />
          {canWrite && <PieceMovementForm parts={available.parts} done={reload} />}
        </>
      )}
      <PieceMovements revision={movesRevision} refresh={reload} parts={partsOf(capacity.value)} />
      {canStock && (
        <>
          <ReplenishmentSimulator />
          <WeeklyReplenishment />
        </>
      )}
    </>
  );
}
