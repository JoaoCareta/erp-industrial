import React, { useEffect, useId, useRef, useState } from "react";
import { DataTable } from "@erp/shared/ui/DataTable";
import { goTo } from "@erp/shared/ui/goTo";
import { peopleCells, peopleColumns, peopleIn, peopleSectors, personNotes, type Person } from "../domain/people";
import type { Period } from "../domain/productivity";
import { PersonReports } from "./PersonReports";

type Props = { people: Person[] | null | undefined; period: Period; revision: number };

/**
 * O total de cada pessoa no período e, no clique do nome, os apontamentos dela. Sem [people] (relatório em leitura ou quem
 * não vê nomes) não mostra nada, e a escolha fica guardada: o setor e a pessoa que somem do período deixam de valer
 * enquanto não aparecem e voltam com ele.
 */
export function PeopleSection({ people, period, revision }: Readonly<Props>) {
  const [sector, setSector] = useState("");
  const [open, setOpen] = useState<{ id: string } | null>(null);
  const title = useRef<HTMLHeadingElement>(null);
  const block = useId();
  // Só o clique num nome leva ao título; o bloco que volta com o período novo não tira a pessoa de onde está.
  useEffect(() => goTo(title.current), [open]);
  if (!people) return null;
  const sectors = peopleSectors(people);
  const chosen = sectors.some(({ id }) => id === sector) ? sector : "";
  const shown = peopleIn(people, chosen);
  const person = shown.find(({ id }) => id === open?.id);
  const rows = shown.map((row) => ({
    id: row.id,
    cells: [
      <div key="person">
        <button
          type="button"
          aria-expanded={row === person}
          aria-controls={row === person ? block : undefined}
          onClick={() => setOpen(row === person ? null : { id: row.id })}
        >
          {row.name}
        </button>
        <small>{row.sectors.join(", ")}</small>
        {personNotes(row.output).map((note) => (
          <small key={note}>{note}</small>
        ))}
      </div>,
      ...peopleCells(row.output),
    ],
  }));
  return (
    <>
      <h2>Produtividade por funcionário</h2>
      {rows.length > 0 ? (
        <>
          <div className="shift-dates">
            <label>
              {"Setor "}
              <select value={chosen} onChange={(e) => setSector(e.target.value)}>
                <option value="">Todos os setores</option>
                {sectors.map(({ id, name }) => (
                  <option key={id} value={id}>
                    {name}
                  </option>
                ))}
              </select>
            </label>
          </div>
          <DataTable columns={peopleColumns} rows={rows} />
          <p>
            <b>Tempo medido</b>: do Iniciar ao apontamento, só no horário da equipe (sem noite e sem almoço).{" "}
            <b>Eficiência</b>: tempo da ficha ÷ tempo medido, só nos apontamentos com tempo medido.
          </p>
          <p>Clique no nome para ver os apontamentos da pessoa.</p>
          {person && (
            <PersonReports
              key={person.id}
              id={block}
              person={person}
              sector={chosen}
              period={period}
              revision={revision}
              title={title}
            />
          )}
        </>
      ) : (
        <p>Ninguém apontou no período.</p>
      )}
    </>
  );
}
