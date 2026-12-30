import { useEffect, useState } from "react";
import { ApiError, type ApiClient, Status } from "@erp/shared/api/http";
import type { components } from "@erp/shared/api/schema";

/** Intervalo de atualização da tela que passou do limite de esperas: o mesmo da releitura periódica do painel. */
const CROWDED_RETRY_MS = 30_000;
/** Pausa depois de uma falha comum, antes de pedir as mudanças de novo. */
const RETRY_MS = 3000;
/** Janela que junta os avanços de uma rajada numa releitura só, feita no fim dela. */
const BURST_MS = 1000;

/** Pausa depois de uma falha: a recusa por telas demais (409) marca a tela e espera a releitura de 30 s. */
function failureDelay(error: unknown, crowd: (crowded: boolean) => void): number {
  if (!(error instanceof ApiError && error.status === Status.CONFLICT)) return RETRY_MS;
  crowd(true);
  return CROWDED_RETRY_MS;
}

/**
 * Revalida o painel quando o cursor da fábrica avança. O primeiro cursor, na abertura e na volta à aba, só marca o ponto de
 * partida: os blocos acabaram de ler, e reler ali dobrava todas as consultas (o que mudar nesse instante chega na releitura
 * de 30 s). Os avanços de uma mesma janela de 1 s viram uma releitura só, depois do último.
 * Com o painel aberto em telas demais, o servidor recusa a espera (409): esta tela continua com a releitura de 30 s,
 * tenta a espera de novo no mesmo intervalo e devolve `true` enquanto estiver nessa situação.
 */
export function useDashboardChanges(api: ApiClient, update: () => void, enabled = true): boolean {
  const [crowded, setCrowded] = useState(false);
  useEffect(() => {
    if (!enabled) return;
    let controller: AbortController | undefined;
    let timer: number | undefined;
    let burst: number | undefined;
    let revision = "";
    let opening = true;
    function changed() {
      burst ??= window.setTimeout(() => {
        burst = undefined;
        update();
      }, BURST_MS);
    }
    function stop() {
      window.clearTimeout(timer);
      window.clearTimeout(burst);
      burst = undefined;
      controller?.abort();
    }
    async function poll(signal: AbortSignal) {
      let delay = 250;
      try {
        const path = "dashboard/changes" + (revision ? "?after=" + encodeURIComponent(revision) : "");
        const next = await api<components["schemas"]["DashboardRevision"]>(path, "GET", undefined, signal);
        if (signal.aborted) return;
        if (typeof next?.revision !== "string" || !next.revision) throw new Error("Revisão da fábrica indisponível");
        setCrowded(false);
        if (next.revision !== revision) {
          revision = next.revision;
          if (!opening) changed();
        }
      } catch (error) {
        delay = failureDelay(error, setCrowded);
      }
      opening = false;
      if (!signal.aborted) timer = window.setTimeout(() => void poll(signal), delay);
    }
    function connect() {
      stop();
      if (document.visibilityState !== "visible") return;
      // Sem a revisão antiga o servidor responde na hora, e o fato seguinte já não conta como abertura.
      revision = "";
      opening = true;
      controller = new AbortController();
      void poll(controller.signal);
    }
    connect();
    document.addEventListener("visibilitychange", connect);
    return () => {
      stop();
      document.removeEventListener("visibilitychange", connect);
    };
  }, [api, update, enabled]);
  return enabled && crowded;
}
