import React, { type ReactNode } from "react";
import { formatDateTime } from "@erp/shared/format/dates";
import { useRead, useSnapshotExpiry } from "@erp/shared/reads/useRead";
import { useApi, useTimeZone } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";

type Snapshot<T> = { asOf: string; expiresAt?: string | null; rows: T[] };
type Props<T> = {
  title: string;
  source: string;
  empty: string;
  refresh: number;
  /** Alerta: o bloco só aparece quando há linhas (ou a falha da leitura). */
  quiet?: boolean;
  children: (rows: T[]) => ReactNode;
};

/** Bloco da situação atual com o instante da leitura e a revalidação quando o dado mais antigo expira. */
export function SnapshotBlock<T>({ title, source, empty, refresh, quiet, children }: Readonly<Props<T>>) {
  const api = useApi();
  const timeZone = useTimeZone();
  const result = useRead<Snapshot<T>>(api, "dashboard/current/" + source, refresh);
  const value = result.value;
  useSnapshotExpiry(value === "error" ? null : value, result.reload);
  if (quiet && (value === null || (value !== "error" && !value.rows.length))) return null;
  return (
    <section className={"shift-block shift-" + source} aria-label={title}>
      <h3>{title}</h3>
      {value !== null && value !== "error" && (
        <>
          <p className="shift-stamp">
            Última atualização <time dateTime={value.asOf}>{formatDateTime(value.asOf, timeZone, true)}</time>
          </p>
          {value.rows.length ? children(value.rows) : <p>{empty}</p>}
        </>
      )}
      {value === null && <StatusLine>Consultando…</StatusLine>}
      {value === "error" && (
        <ReadError retry={result.reload} message={"Falha ao atualizar " + title.toLocaleLowerCase("pt-BR") + "."} />
      )}
    </section>
  );
}
