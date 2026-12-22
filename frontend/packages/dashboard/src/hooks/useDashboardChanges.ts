import { useEffect, useState } from "react";
import { ApiError, type ApiClient, Status } from "@erp/shared/api/http";

/** Intervalo de atualização da tela que passou do limite de esperas: o mesmo da releitura periódica do painel. */
const CROWDED_RETRY_MS = 30_000;
/** Pausa depois de uma falha comum, antes de pedir as mudanças de novo. */
const RETRY_MS = 3000;

/** Pausa depois de uma falha: a recusa por telas demais (409) marca a tela e espera a releitura de 30 s. */
function failureDelay(error: unknown, crowd: (crowded: boolean) => void): number {
  if (!(error instanceof ApiError && error.status === Status.CONFLICT)) return RETRY_MS;
  crowd(true);
  return CROWDED_RETRY_MS;
}

/**
 * Revalida o painel quando o cursor da fábrica avança. O primeiro cursor da abertura só marca o ponto de partida: os blocos
 * acabaram de ler, e reler ali dobrava todas as consultas (o que mudar nesse instante chega na releitura de 30 s).
 * A pausa entre pedidos agrupa lançamentos sucessivos.
 * Com o painel aberto em telas demais, o servidor recusa a espera (409): esta tela continua com a releitura de 30 s,
 * tenta a espera de novo no mesmo intervalo e devolve `true` enquanto estiver nessa situação.
 */
export function useDashboardChanges(api: ApiClient, update: () => void, enabled = true): boolean {
  const [crowded, setCrowded] = useState(false);
  useEffect(() => {
    if (!enabled) return;
    let controller: AbortController | undefined;
    let timer: number | undefined;
    let revision = "";
    let opening = true;
    function stop() {
      window.clearTimeout(timer);
      controller?.abort();
    }
    async function poll(signal: AbortSignal) {
      let delay = 250;
      try {
        const path = "dashboard/changes" + (revision ? "?after=" + encodeURIComponent(revision) : "");
        const next = await api<{ revision: string }>(path, "GET", undefined, signal);
        if (signal.aborted) return;
        if (typeof next?.revision !== "string" || !next.revision) throw new Error("Revisão da fábrica indisponível");
        setCrowded(false);
        if (next.revision !== revision) {
          revision = next.revision;
          if (!opening) update();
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
