import { useEffect } from "react";
import type { ApiClient } from "../../shared/api/http";

/** Revalida o painel após o primeiro cursor e seus avanços. A pausa entre pedidos agrupa lançamentos sucessivos. */
export function useDashboardChanges(api: ApiClient, update: () => void, enabled = true) {
  useEffect(() => {
    if (!enabled) return;
    let controller: AbortController | undefined;
    let timer: number | undefined;
    let revision = "";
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
        if (next.revision !== revision) {
          revision = next.revision;
          update();
        }
      } catch {
        delay = 3000;
      }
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
}
