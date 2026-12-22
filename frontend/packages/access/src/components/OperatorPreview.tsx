import React from "react";
import { pluralOf } from "@erp/shared/domain/plural";
import { displayInteger } from "@erp/shared/format/quantity";
import { stageLabel } from "@erp/shared/navigation/routes";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { goTo } from "@erp/shared/ui/goTo";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { administrationPaths } from "../api";
import type { Person, Preview } from "../domain/administration";

type Lane = Preview["lanes"][number];
type Ticket = Lane["cards"][number];

/** `2 disponíveis`, `1 concluída`, `19 unidades concluídas`: as palavras do cartão do Kanban. */
function countText(count: number, finished: boolean, ofProduct: boolean) {
  if (!finished) return displayInteger(count) + pluralOf(count, " disponível", " disponíveis");
  const done = pluralOf(count, "concluída", "concluídas");
  return displayInteger(count) + " " + (ofProduct ? pluralOf(count, "unidade ", "unidades ") : "") + done;
}

/**
 * O cartão do Kanban com o que a prévia recebe. O servidor não manda o andamento da etapa: sem ele não há barra. O
 * "Responsável" (o último apontamento) fica de fora, porque o cartão do Kanban não o mostra.
 */
function PreviewCard({ card, finished }: Readonly<{ card: Ticket; finished: boolean }>) {
  const field = (label: string) => card.fields.find((item) => item.label === label)?.value;
  const [quantity, product] = [field("Quantidade"), field("Produto")];
  const released = card.fields.filter(({ label }) => !["Quantidade", "Produto", "Responsável"].includes(label));
  const count = Number(quantity);
  const short = !finished && count < 0;
  return (
    <article className="ua-ticket">
      <span className="ua-ticket-order">{card.order}</span>
      <strong>{card.label}</strong>
      {product && product !== card.label && <span className="ua-ticket-product">{product}</span>}
      {released.map(({ label, value }) => (
        <span key={label}>
          {label} · {value}
        </span>
      ))}
      {quantity && (
        <span className={short ? "ua-ticket-count is-short" : "ua-ticket-count"}>
          {countText(count, finished, product === card.label)}
          {short && <small>Apontado além do recebido. Confira.</small>}
        </span>
      )}
    </article>
  );
}

/** O quadro com o desenho do Kanban de produção, só para olhar: os cartões não abrem. */
function PreviewLanes({ preview }: Readonly<{ preview: Preview }>) {
  if (!preview.available) return <p>Esta pessoa não tem acesso ao Kanban.</p>;
  if (!preview.lanes.length) return <p>Nenhum cartão disponível.</p>;
  return (
    <div className="ua-lanes">
      {preview.lanes.map((lane) => {
        const finished = lane.name === "Concluído";
        return (
          <section
            className="ua-lane"
            data-tone={finished ? "done" : undefined}
            data-empty={!lane.cards.length || undefined}
            key={JSON.stringify([lane.name, !!lane.product])}
          >
            <header>
              <h3>{stageLabel(lane.name, lane.product)}</h3>
              <span aria-label={lane.cards.length + " cartões"}>{lane.cards.length}</span>
            </header>
            {!lane.cards.length && <p className="ua-lane-empty">Sem peças nesta etapa</p>}
            {lane.cards.map((card) => (
              <PreviewCard key={card.order + "|" + card.label} card={card} finished={finished} />
            ))}
          </section>
        );
      })}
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
