import { useLayoutEffect, useRef, useState } from "react";
import { useDebounced, usePagedRead } from "@erp/shared/reads/usePagedRead";
import { loaded, useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { goTo } from "@erp/shared/ui/goTo";
import { outsourcingPaths } from "../api";
import { OPEN_LOTS, type Shipment } from "../domain/lots";

const sameLot = (lot: Shipment | null, id: string | undefined) => (lot?.id === id ? lot : null);

/**
 * O lote escolhido, mesmo fora da página ([rows], nula enquanto carrega): o link de outra tela, ou o lote que o retorno
 * encerrou e saiu dos lotes em aberto. Enquanto esse é lido fica o último visto, e o detalhe não pula para outro lote nem
 * perde a mensagem.
 */
function useChosen(id: string | undefined, rows: Shipment[] | null, revision: number) {
  const listed = rows?.find((s) => s.id === id);
  const outside = rows && !listed ? id : undefined;
  const single = useRead<Shipment>(useApi(), outside ? outsourcingPaths.shipment(outside) : null, revision);
  const found = listed ?? loaded(single.value);
  const [last, setLast] = useState<Shipment | null>(null);
  if (found && found !== last) setLast(found);
  const lot = found ?? sameLot(last, id);
  return { lot, missing: !lot && single.value === "error" ? single : null };
}

/** A página de lotes com o filtro no servidor e o lote aberto; sem lote escolhido, o primeiro da página. */
export function useLots(lotId: string | undefined, revision: number) {
  const [filter, setFilter] = useState({ q: "", state: OPEN_LOTS });
  const q = useDebounced(filter.q.trim());
  const shipments = usePagedRead<Shipment>(useApi(), outsourcingPaths.shipments({ ...filter, q }), revision);
  const [selected, setSelected] = useState(lotId);
  // Nulo enquanto carrega e na falha, que o painel dos lotes mostra.
  const rows = loaded(shipments.items);
  const { lot: chosen, missing } = useChosen(selected, rows, revision);
  const lot = selected === undefined ? rows?.[0] : chosen;

  const heading = useRef<HTMLHeadingElement>(null);
  /** O lote pedido (clique, link do Painel, remessa nova): quando ele chega à tela, ela vai até ele, uma vez só. */
  const wanted = useRef(lotId);
  const arrive = () => {
    if (wanted.current === undefined || wanted.current !== lot?.id || !heading.current) return;
    wanted.current = undefined;
    goTo(heading.current);
  };
  // Antes de pintar: o lote já aparece com o foco e a tela no lugar, sem salto.
  useLayoutEffect(arrive);
  return {
    shipments,
    rows: rows ?? [],
    filter,
    setFilter,
    lot,
    /** O lote pedido que não pôde ser lido. */
    missing,
    heading,
    open: (id: string) => {
      wanted.current = id;
      setSelected(id);
      arrive();
    },
    /** Depois de um registro, o foco volta ao título do lote, que segue aberto mesmo que saia do filtro. */
    focus: () => {
      setSelected(lot?.id);
      heading.current?.focus();
    },
  };
}
