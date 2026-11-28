import { useCallback, useEffect, useState } from "react";
import type { RequestApi } from "./Workspace";

/** A read belongs to the mounted view. Ignore late responses after navigation or a retry. */
export function useRead<T>(api: RequestApi, path: string | null, refreshKey = 0) {
  const [result, store] = useState<{path:string|null; value:T|"error"|null} | null>(null);
  const value=result?.path===path && result ? result.value : null;
  const setValue=(next:T|"error"|null)=>store({path,value:next});
  const [generation, refresh] = useState(0);
  useEffect(() => {
    if (path === null) return;
    const controller = new AbortController();
    const { signal } = controller;
    api<T>(path, "GET", undefined, signal).then(
      result => { if (!signal.aborted) setValue(result); },
      () => { if (!signal.aborted) setValue("error"); },
    );
    return () => controller.abort();
  }, [api, path, generation, refreshKey]);
  const reload=useCallback(()=>{ store({path,value:null}); refresh(n=>n+1); },[path]);
  return { value, setValue, reload };
}

/** Agenda a próxima baixa que sai da janela pelo intervalo entre os dois instantes do servidor. */
export function useSnapshotExpiry(snapshot:{asOf:string;expiresAt?:string|null}|null, reload:()=>void) {
  useEffect(()=>{
    if (!snapshot?.expiresAt) return;
    const delay=Date.parse(snapshot.expiresAt)-Date.parse(snapshot.asOf);
    const timer=window.setTimeout(reload,Math.max(1,delay+1));
    return ()=>window.clearTimeout(timer);
  },[snapshot,reload]);
}
