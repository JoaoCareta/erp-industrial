import React from "react";
import { useRead } from "../../shared/reads/useRead";
import { useApi } from "../../shared/session/PlantSession";
import { administrationPaths } from "../api";
import type { Person, Preview } from "../domain/administration";

function PreviewLanes({ preview }: { preview: Preview }) {
  if (!preview.available) return <p>Esta pessoa não tem acesso ao Kanban.</p>;
  return (
    <>
      <h3>Kanban de produção</h3>
      {!preview.lanes.length && <p>Nenhum cartão disponível.</p>}
      <div className="ua-cards">
        {preview.lanes.map((lane, laneIndex) => (
          <section className="ua-card" key={laneIndex}>
            <h3>{lane.name}</h3>
            {!lane.cards.length && <p>Nenhum cartão nesta etapa.</p>}
            {lane.cards.map((card, cardIndex) => (
              <article className="ua-ticket" key={cardIndex}>
                <strong>{card.order}</strong>
                <p>{card.label}</p>
                <dl>
                  {card.fields.map((field, index) => (
                    <div key={index}>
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
export function OperatorPreview({ person, back }: { person: Person; back: () => void }) {
  const { value, reload } = useRead<Preview>(useApi(), administrationPaths.preview(person.id));
  return (
    <section className="ua-section" aria-label={"Kanban de " + person.name}>
      <div className="ua-heading">
        <h2>Visão de {person.name}</h2>
        <button onClick={back}>Voltar à ficha</button>
      </div>
      {value === "error" ? (
        <>
          <p role="status">Prévia indisponível.</p>
          <button onClick={reload}>Tentar novamente</button>
        </>
      ) : !value ? (
        <p role="status">Consultando o acesso ao Kanban…</p>
      ) : (
        <PreviewLanes preview={value} />
      )}
    </section>
  );
}
