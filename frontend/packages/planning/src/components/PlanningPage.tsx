import React, { useState } from "react";
import { useLiveRefresh } from "@erp/shared/reads/useLiveRefresh";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useAllowed } from "@erp/shared/session/PlantSession";
import { goTo } from "@erp/shared/ui/goTo";
import { ReadError } from "@erp/shared/ui/ReadError";
import { planningPaths } from "../api";
import type { Capacity, PublishedSheet } from "../domain/assembly";
import { AssemblySeparation } from "./AssemblySeparation";
import { ReplenishmentSimulator } from "./ReplenishmentSimulator";
import { FortnightAreas } from "./FortnightAreas";
import { Loading } from "@erp/shared/ui/Loading";

type Props = { sheet?: { productId: string; version: number } };

/** A quinzena relê a cada minuto com a aba visível, no foco e à meia-noite da fábrica. */
const REFRESH_MS = 60_000;

/** A primeira opção diz por que a lista está vazia. */
function hintOf(products: PublishedSheet[] | null): string {
  if (!products) return "Consultando as fichas…";
  return products.length ? "Selecione" : "Nenhuma ficha publicada";
}

function SheetPicker({ selection, select }: Readonly<{ selection: string; select: (value: string) => void }>) {
  const api = useApi();
  const products = useRead<PublishedSheet[]>(api, planningPaths.products);
  if (products.value === "error")
    return <ReadError retry={products.reload} message="Não foi possível carregar as fichas publicadas." />;
  return (
    <label>
      Ficha publicada{" "}
      <select value={selection} onChange={(e) => select(e.target.value)}>
        <option value="">{hintOf(products.value)}</option>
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

/** A escolha guarda a ficha num texto só: `produto|versão`. */
function sheetOf(selection: string) {
  const [productId = "", version = ""] = selection.split("|");
  return { productId, version };
}

/** Quanto dá para montar com a ficha escolhida; quem chega pelo Painel com a ficha pronta vai direto a este cartão. */
function AssemblyCard({ sheet }: Readonly<Props>) {
  const api = useApi();
  const [selection, setSelection] = useState(sheet ? sheet.productId + "|" + sheet.version : "");
  const [generation, setGeneration] = useState(0);
  const { productId, version } = sheetOf(selection);
  const capacity = useRead<Capacity>(api, selection ? planningPaths.capacity(productId, version) : null, generation);
  const available = capacity.value && capacity.value !== "error" ? capacity.value : null;
  return (
    <section>
      <h2 ref={sheet ? goTo : undefined} tabIndex={-1}>
        Montagem por ficha
      </h2>
      <p>Escolha a ficha para ver quantas unidades dá para montar e separar as peças de uma OS.</p>
      <SheetPicker selection={selection} select={setSelection} />
      {capacity.value === "error" && (
        <ReadError
          retry={capacity.reload}
          message="Não foi possível carregar a capacidade desta ficha."
          refusal={capacity.refusal}
        />
      )}
      {selection && !capacity.value && <Loading>Consultando componentes da ficha…</Loading>}
      {selection && available && (
        <AssemblySeparation
          key={selection}
          productId={productId}
          version={version}
          capacity={available}
          refresh={() => setGeneration((n) => n + 1)}
        />
      )}
    </section>
  );
}

/**
 * Planejamento: a tendência e a sugestão da quinzena, a capacidade por ficha com o saldo de peças e o simulador de reposição.
 * A ficha pedida ([sheet]) vem antes da quinzena, que chega depois e a empurraria para fora da vista.
 */
export function PlanningPage({ sheet }: Readonly<Props>) {
  const canStock = useAllowed("stock.unit", "stock.read");
  const { revision } = useLiveRefresh(REFRESH_MS);
  const assembly = <AssemblyCard sheet={sheet} />;
  return (
    <>
      {sheet && assembly}
      {canStock && <FortnightAreas path={planningPaths.fortnight} refresh={revision} />}
      {!sheet && assembly}
      {canStock && <ReplenishmentSimulator />}
    </>
  );
}
