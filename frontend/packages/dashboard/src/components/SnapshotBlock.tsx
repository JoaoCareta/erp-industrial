import React, { useEffect, type ReactNode } from "react";
import { loaded, useRead, useSnapshotExpiry } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";

type Snapshot<T> = { asOf: string; expiresAt?: string | null; rows: T[] };
type Props<T> = {
  title: string;
  source: string;
  empty: string;
  refresh: number;
  /** Avisa a hora de cada leitura: a tela mostra uma só, ao lado de "Atualizar". */
  onRead: (asOf: string) => void;
  /** Alerta: o bloco só aparece quando há linhas (ou a falha da leitura). */
  quiet?: boolean;
  children: (rows: T[]) => ReactNode;
};

/** Bloco da situação atual com a revalidação quando o dado mais antigo expira. */
export function SnapshotBlock<T>({ quiet, children, ...props }: Readonly<Props<T>>) {
  const api = useApi();
  const { title, source, empty, refresh, onRead } = props;
  const result = useRead<Snapshot<T>>(api, "dashboard/current/" + source, refresh);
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
      {result.value === null && <StatusLine>Consultando…</StatusLine>}
      {failed && (
        <ReadError retry={result.reload} message={"Falha ao atualizar " + title.toLocaleLowerCase("pt-BR") + "."} />
      )}
    </section>
  );
}
