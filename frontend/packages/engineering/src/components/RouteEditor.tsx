import React, { useContext, useRef, useState, type ButtonHTMLAttributes, type ReactNode } from "react";
import type { Catalog, Kind } from "../domain/catalog";
import { cleanText, normalizeSteps, standardSteps, stepChoices, STEP_NAME_MAX, type RouteStep } from "../domain/sheet";
import { SectorSteps } from "./SectorSteps";
import { StepCard } from "./StepCard";

type Props = {
  title: string;
  steps: RouteStep[];
  update: (steps: RouteStep[]) => void;
  all: Catalog;
  onCatalog: (kind: Kind) => void;
  /** Campos a mais no cartão de uma etapa, como os do corte. */
  extra?: (step: RouteStep) => ReactNode;
};

const same = (a: string, b: string) => a.toLocaleLowerCase("pt-BR") === b.toLocaleLowerCase("pt-BR");

/** Inclui a etapa respeitando a ordem da lista de escolhas; a digitada, fora da lista, vai para o fim. */
function insertStep(steps: RouteStep[], choices: string[], step: RouteStep): RouteStep[] {
  const rank = (name: string) => {
    const index = choices.findIndex((choice) => same(choice, name));
    return index < 0 ? choices.length : index;
  };
  const index = steps.findIndex((s) => rank(s.name) > rank(step.name));
  const next = [...steps];
  next.splice(index < 0 ? next.length : index, 0, step);
  return next;
}

/** Etapa digitada; Enter inclui sem enviar a ficha. */
function NewStep({ add }: Readonly<{ add: (step: string) => void }>) {
  const [name, setName] = useState("");
  const include = () => {
    const step = cleanText(name);
    if (step) add(step);
    setName("");
  };
  return (
    <div className="row pricing-fields">
      <label>
        Nova etapa{" "}
        <input
          maxLength={STEP_NAME_MAX}
          value={name}
          onChange={(e) => setName(e.target.value)}
          onKeyDown={(e) => {
            if (e.key !== "Enter") return;
            e.preventDefault();
            include();
          }}
        />
      </label>
      <button type="button" onClick={include}>
        Incluir etapa
      </button>
    </div>
  );
}

/**
 * Roteiro em cartões, na ordem de execução. As escolhas são as etapas padrão e os setores-etapa da fábrica; a etapa
 * digitada só existe no roteiro, então "Excluir etapa" a tira da tela.
 */
export function RouteEditor({ title, steps, update, all, onCatalog, extra }: Readonly<Props>) {
  const sectors = useContext(SectorSteps);
  const choices = stepChoices(
    standardSteps,
    sectors.map((sector) => sector.name),
  );
  const has = (name: string) => steps.some((step) => same(step.name, name));
  function add(name: string) {
    const choice = choices.find((c) => same(c, name)) ?? name;
    if (!has(choice)) update(insertStep(steps, choices, normalizeSteps([choice], undefined, sectors)[0]));
  }
  const dragged = useRef<number | null>(null);
  function move(from: number, to: number) {
    if (to < 0 || to >= steps.length || from === to) return;
    const next = [...steps];
    next.splice(to, 0, next.splice(from, 1)[0]);
    update(next);
  }
  const handle = (i: number, name: string): ButtonHTMLAttributes<HTMLButtonElement> => ({
    draggable: true,
    onDragStart: (event) => {
      dragged.current = i;
      event.dataTransfer.setData("text/plain", name);
    },
    onDragOver: (event) => event.preventDefault(),
    onDrop: (event) => {
      event.preventDefault();
      if (dragged.current !== null) move(dragged.current, i);
      dragged.current = null;
    },
    onDragEnd: () => {
      dragged.current = null;
    },
    onKeyDown: (event) => {
      if (!["ArrowLeft", "ArrowRight"].includes(event.key)) return;
      event.preventDefault();
      move(i, i + (event.key === "ArrowLeft" ? -1 : 1));
    },
  });
  return (
    <div className="route-editor">
      <strong>{title}</strong>
      <div className="route-choices">
        {choices.map((choice) => (
          <label key={choice}>
            <input
              type="checkbox"
              checked={has(choice)}
              onChange={(event) =>
                event.target.checked ? add(choice) : update(steps.filter((s) => !same(s.name, choice)))
              }
            />
            {choice}
          </label>
        ))}
      </div>
      <NewStep add={add} />
      <p>Escolha o setor de cada etapa: a equipe dele vê e aponta a etapa no painel. Arraste para alterar a ordem.</p>
      <ol className="route-preview" aria-label="Prévia do roteiro">
        {steps.map((step, i) => (
          <StepCard
            key={step.name}
            step={step}
            handle={handle(i, step.name)}
            update={(next) => update(steps.map((s, j) => (j === i ? next : s)))}
            remove={() => update(steps.filter((_, j) => j !== i))}
            all={all}
            onCatalog={onCatalog}
          >
            {extra?.(step)}
          </StepCard>
        ))}
      </ol>
    </div>
  );
}
