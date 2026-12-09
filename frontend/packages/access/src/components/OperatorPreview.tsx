import React from "react";
import { stageLabel } from "@erp/shared/navigation/routes";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { administrationPaths } from "../api";
import type { Person, Preview } from "../domain/administration";

function PreviewLanes({ preview }: Readonly<{ preview: Preview }>) {
  if (!preview.available) return <p>Esta pessoa não tem acesso ao Kanban.</p>;
  return (
    <>
      <h3>Kanban de produção</h3>
      {!preview.lanes.length && <p>Nenhum cartão disponível.</p>}
      <div className="ua-cards">
        {preview.lanes.map((lane) => (
          <section className="ua-card" key={JSON.stringify([lane.name, !!lane.product])}>
            <h3>{stageLabel(lane.name, lane.product)}</h3>
            {!lane.cards.length && <p>Nenhum cartão nesta etapa.</p>}
            {lane.cards.map((card) => (
              <article className="ua-ticket" key={card.order + "|" + card.label}>
                <strong>{card.order}</strong>
                <p>{card.label}</p>
                <dl>
                  {card.fields.map((field) => (
                    <div key={field.label}>
                      <dt>{field.label}</dt>
                      <dd>{field.value}</dd>
                    </div>
                  ))}
                </dl>
              </article>
            ))}
          </section>
        ))}
      </div>
    </>
  );
}

/** The board exactly as the server shows it to the selected person. */
export function OperatorPreview({ person, back }: Readonly<{ person: Person; back: () => void }>) {
  const { value, reload } = useRead<Preview>(useApi(), administrationPaths.preview(person.id));
  return (
    <section className="ua-section" aria-label={"Kanban de " + person.name}>
      <div className="ua-heading">
        <h2>Visão de {person.name}</h2>
        <button onClick={back}>Voltar à ficha</button>
      </div>
      {value === "error" && (
        <>
          <p>
            <output>Prévia indisponível.</output>
          </p>
          <button onClick={reload}>Tentar novamente</button>
        </>
      )}
      {value === null && <StatusLine>Consultando o acesso ao Kanban…</StatusLine>}
      {value && value !== "error" && <PreviewLanes preview={value} />}
    </section>
  );
}
