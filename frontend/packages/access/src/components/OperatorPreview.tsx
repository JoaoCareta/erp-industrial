import React from "react";
import { stageLabel } from "@erp/shared/navigation/routes";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { goTo } from "@erp/shared/ui/goTo";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { administrationPaths } from "../api";
import type { Person, Preview } from "../domain/administration";

/** As cores das raias seguem o Kanban: a primeira etapa, as seguintes e a Concluído. */
function laneTone(name: string, index: number) {
  if (name === "Concluído") return "done";
  return index === 0 ? "first" : "next";
}

/** O quadro com o desenho do Kanban de produção, só para olhar: os cartões não abrem. */
function PreviewLanes({ preview }: Readonly<{ preview: Preview }>) {
  if (!preview.available) return <p>Esta pessoa não tem acesso ao Kanban.</p>;
  if (!preview.lanes.length) return <p>Nenhum cartão disponível.</p>;
  return (
    <div className="ua-lanes">
      {preview.lanes.map((lane, index) => (
        <section
          className="ua-lane"
          data-tone={laneTone(lane.name, index)}
          key={JSON.stringify([lane.name, !!lane.product])}
        >
          <header>
            <h3>{stageLabel(lane.name, lane.product)}</h3>
            <span>{lane.cards.length}</span>
          </header>
          {!lane.cards.length && <p className="ua-lane-empty">Sem peças nesta etapa</p>}
          {lane.cards.map((card) => (
            <article className="ua-ticket" key={card.order + "|" + card.label}>
              <span>{card.order}</span>
              <strong>{card.label}</strong>
              {card.fields.map((field) => (
                <small key={field.label}>
                  {field.label} · {field.value}
                </small>
              ))}
            </article>
          ))}
        </section>
      ))}
    </div>
  );
}

/** The board exactly as the server shows it to the selected person. */
export function OperatorPreview({ person, back }: Readonly<{ person: Person; back: () => void }>) {
  const { value, reload, refusal } = useRead<Preview>(useApi(), administrationPaths.preview(person.id));
  return (
    <section className="ua-section" aria-label={"Kanban de " + person.name}>
      <div className="page-actions">
        <h2 tabIndex={-1} ref={goTo}>
          Visão de {person.name}
        </h2>
        <button onClick={back}>Voltar à ficha</button>
      </div>
      {value === "error" && (
        <ReadError retry={reload} refusal={refusal} message={`Não foi possível carregar o Kanban de ${person.name}.`} />
      )}
      {value === null && <StatusLine>Consultando o acesso ao Kanban…</StatusLine>}
      {value && value !== "error" && <PreviewLanes preview={value} />}
    </section>
  );
}
