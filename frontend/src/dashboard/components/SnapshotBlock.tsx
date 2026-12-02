import React, { type ReactNode } from "react";
import { formatDateTime } from "../../shared/format/dates";
import { useRead, useSnapshotExpiry } from "../../shared/reads/useRead";
import { useApi, useTimeZone } from "../../shared/session/PlantSession";
import { ReadError } from "../../shared/ui/ReadError";

type Snapshot<T> = { asOf: string; expiresAt?: string | null; rows: T[] };
type Props<T> = { title: string; source: string; empty: string; refresh: number; children: (rows: T[]) => ReactNode };

/** Bloco da situação atual com o instante da leitura e a revalidação quando o dado mais antigo expira. */
export function SnapshotBlock<T>({ title, source, empty, refresh, children }: Props<T>) {
  const api = useApi();
  const timeZone = useTimeZone();
  const result = useRead<Snapshot<T>>(api, "dashboard/current/" + source, refresh);
  const value = result.value;
  useSnapshotExpiry(value === "error" ? null : value, result.reload);
  return (
    <section className={"shift-block shift-" + source} aria-label={title}>
      <h3>{title}</h3>
      {value === "error" ? (
        <ReadError retry={result.reload} message={"Falha ao atualizar " + title.toLocaleLowerCase("pt-BR") + "."} />
      ) : value === null ? (
        <p role="status">Consultando…</p>
      ) : (
        <>
          <p className="shift-stamp">
            Última atualização <time dateTime={value.asOf}>{formatDateTime(value.asOf, timeZone, true)}</time>
          </p>
          {value.rows.length ? children(value.rows) : <p>{empty}</p>}
        </>
      )}
    </section>
  );
}
