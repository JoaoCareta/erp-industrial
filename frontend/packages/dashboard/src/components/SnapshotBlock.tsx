import React, { useEffect, type ReactNode } from "react";
import type { components } from "@erp/shared/api/schema";
import { loaded, useRead, useSnapshotExpiry } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { Loading } from "@erp/shared/ui/Loading";

type Schemas = components["schemas"];
/** O que `dashboard/current/{source}` devolve. */
type Snapshots = {
  "stock-alerts": Schemas["StockAlertSnapshot"];
  outsourcing: Schemas["ServiceSnapshot"];
  stages: Schemas["StageSnapshot"];
  assembly: Schemas["AssemblySnapshot"];
};
type Props<S extends keyof Snapshots> = {
  title: string;
  source: S;
  empty: string;
  refresh: number;
  /** Avisa a hora de cada leitura: a tela mostra uma só, ao lado de "Atualizar". */
  onRead: (asOf: string) => void;
  /** Alerta: o bloco só aparece quando há linhas (ou a falha da leitura). */
  quiet?: boolean;
  children: (rows: Snapshots[S]["rows"]) => ReactNode;
};

/** Bloco da situação atual com a revalidação quando o dado mais antigo expira. */
export function SnapshotBlock<S extends keyof Snapshots>({ quiet, children, ...props }: Readonly<Props<S>>) {
  const api = useApi();
  const { title, source, empty, refresh, onRead } = props;
  const result = useRead<Snapshots[S]>(api, "dashboard/current/" + source, refresh, true);
  const snapshot = loaded(result.value);
  useSnapshotExpiry(snapshot, result.reload);
  const asOf = snapshot?.asOf;
  useEffect(() => {
    if (asOf) onRead(asOf);
  }, [asOf, onRead]);
  const failed = result.value === "error";
  if (quiet && !failed && !snapshot?.rows.length) return null;
  return (
    <section className={"shift-block shift-" + source} aria-label={title}>
      <h3>{title}</h3>
      {snapshot && (snapshot.rows.length ? children(snapshot.rows) : <p>{empty}</p>)}
      {result.value === null && <Loading>Consultando…</Loading>}
      {failed && (
        <ReadError retry={result.reload} message={"Falha ao atualizar " + title.toLocaleLowerCase("pt-BR") + "."} />
      )}
    </section>
  );
}
