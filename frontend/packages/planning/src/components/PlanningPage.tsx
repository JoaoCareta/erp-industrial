import React, { useState } from "react";
import { useLiveRefresh } from "@erp/shared/reads/useLiveRefresh";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useAllowed } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { planningPaths } from "../api";
import type { Capacity, PublishedSheet } from "../domain/assembly";
import { AssemblySeparation } from "./AssemblySeparation";
import { ReplenishmentSimulator } from "./ReplenishmentSimulator";
import { FortnightAreas } from "./FortnightAreas";
import { StatusLine } from "@erp/shared/ui/StatusLine";

type Props = { sheet?: { productId: string; version: number } };

/** A quinzena relê a cada minuto com a aba visível, no foco e à meia-noite da fábrica. */
const REFRESH_MS = 60_000;

function SheetPicker({ selection, select }: Readonly<{ selection: string; select: (value: string) => void }>) {
  const api = useApi();
  const products = useRead<PublishedSheet[]>(api, planningPaths.products);
  if (products.value === "error") return <ReadError retry={products.reload} />;
  return (
    <label>
      Ficha publicada{" "}
      <select value={selection} onChange={(e) => select(e.target.value)}>
        <option value="">Selecione</option>
        {products.value?.map((p) => (
          <option key={p.productId + p.version} value={p.productId + "|" + p.version}>
            {p.name} · V{p.version}
            {p.removed && " (excluída)"}
          </option>
        ))}
      </select>
    </label>
  );
}

/** Planejamento: a tendência e a sugestão da quinzena, a capacidade por ficha com o saldo de peças e o simulador de reposição. */
export function PlanningPage({ sheet }: Readonly<Props>) {
  const api = useApi();
  const canStock = useAllowed("stock.unit", "stock.read");
  const [selection, setSelection] = useState(sheet ? sheet.productId + "|" + sheet.version : "");
  const [generation, setGeneration] = useState(0);
  const { revision } = useLiveRefresh(REFRESH_MS);
  const [product, version] = selection.split("|");
  const capacity = useRead<Capacity>(api, selection ? planningPaths.capacity(product, version) : null, generation);
  const reload = () => setGeneration((n) => n + 1);
  const available = capacity.value && capacity.value !== "error" ? capacity.value : null;
  return (
    <>
      {canStock && <FortnightAreas path={planningPaths.fortnight} refresh={revision} />}
      <SheetPicker selection={selection} select={setSelection} />
      {capacity.value === "error" && <ReadError retry={capacity.reload} refusal={capacity.refusal} />}
      {selection && !capacity.value && <StatusLine>Consultando componentes da ficha…</StatusLine>}
      {selection && available && (
        <AssemblySeparation
          key={selection}
          productId={product}
          version={version}
          capacity={available}
          refresh={reload}
        />
      )}
      {canStock && <ReplenishmentSimulator />}
    </>
  );
}
