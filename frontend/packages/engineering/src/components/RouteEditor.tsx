import React, { useContext, useMemo, useRef, useState, type ButtonHTMLAttributes, type ReactNode } from "react";
import type { Catalog, Kind } from "../domain/catalog";
import type { Per } from "../domain/cycle";
import { cleanText, normalizeSteps, stepChoices, STEP_NAME_MAX, type RouteStep } from "../domain/sheet";
import { SectorSteps, TypedSteps } from "./SectorSteps";
import { StepCard } from "./StepCard";
import { StepUnit } from "./StepUnit";

type Props = {
  title?: string;
  steps: RouteStep[];
  update: (steps: RouteStep[]) => void;
  all: Catalog;
  onCatalog: (kind: Kind) => void;
  /** O conteúdo a mais no cartão de uma etapa, pelo nome dela: o bloco do corte. */
  extra?: { step?: string; node: ReactNode };
  /** Unidade do tempo e do material dos parâmetros: por kit no produto, por peça ou por unidade do subproduto. */
  per?: Per;
  /** A ficha da peça e a do subproduto não têm material na etapa: o insumo da peça marca onde é consumido. */
  materials?: boolean;
};

/** Os cartões ficam empilhados: ↑ e ↓ movem a etapa; ← e → continuam valendo. */
const arrowSteps = new Map([
  ["ArrowUp", -1],
  ["ArrowLeft", -1],
  ["ArrowDown", 1],
  ["ArrowRight", 1],
]);

const same = (a: string, b: string) => a.toLocaleLowerCase("pt-BR") === b.toLocaleLowerCase("pt-BR");

/**
 * Inclui a etapa respeitando a ordem da lista de escolhas, que já traz a nova no fim quando ela é digitada. A etapa gravada
 * fora da lista (o "corte" de uma ficha antiga sem setor com esse nome) fica onde está: a nova entra depois dela.
 */
function insertStep(steps: RouteStep[], choices: string[], step: RouteStep): RouteStep[] {
  const rank = (name: string) => choices.findIndex((choice) => same(choice, name));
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
 * Roteiro em cartões, na ordem de execução. As escolhas são os setores-etapa da fábrica, com o nome do setor ("Pintura"),
 * e as etapas digitadas nos roteiros da página; a etapa digitada excluída pelo cartão sai também da lista. A etapa
 * gravada com outra grafia ("pintura" de uma ficha antiga) continua marcada no setor dela e com o nome gravado.
 */
export function RouteEditor({
  title = "Etapas da peça",
  steps,
  update,
  all,
  onCatalog,
  extra,
  per = "kit",
  materials = true,
}: Readonly<Props>) {
  const sectors = useContext(SectorSteps);
  const typed = useContext(TypedSteps);
  const choices = stepChoices(
    sectors.map((sector) => sector.name),
    typed.steps,
  );
  const has = (name: string) => steps.some((step) => same(step.name, name));
  function add(name: string) {
    const known = choices.find((c) => same(c, name));
    if (!known) typed.add(name);
    const choice = known ?? name;
    if (!has(choice)) update(insertStep(steps, [...choices, name], normalizeSteps([choice], undefined, sectors)[0]));
  }
  const uncheck = (name: string) => update(steps.filter((s) => !same(s.name, name)));
  /** "Excluir etapa" tira a etapa e, se foi digitada, também a opção dela; desmarcar só a tira do roteiro. */
  function remove(name: string) {
    uncheck(name);
    const typedName = typed.steps.find((s) => same(s, name));
    if (typedName) typed.remove(typedName);
  }
  const unit = useMemo(() => ({ per, materials }), [per, materials]);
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
      const step = arrowSteps.get(event.key);
      if (step === undefined) return;
      event.preventDefault();
      move(i, i + step);
    },
  });
  return (
    <StepUnit.Provider value={unit}>
      <div className="route-editor">
        <strong>{title}</strong>
        <div className="route-choices">
          {choices.map((choice) => (
            <label key={choice}>
              <input
                type="checkbox"
                checked={has(choice)}
                onChange={(event) => (event.target.checked ? add(choice) : uncheck(choice))}
              />
              {choice}
            </label>
          ))}
        </div>
        <NewStep add={add} />
        <p>
          Escolha o setor de cada etapa: a equipe dele vê e aponta a etapa no painel. Arraste o nome ou use as setas ↑ e
          ↓ para alterar a ordem.
        </p>
        <ol className="route-preview" aria-label="Prévia do roteiro">
          {steps.map((step, i) => (
            <StepCard
              key={step.name}
              step={step}
              handle={handle(i, step.name)}
              update={(next) => update(steps.map((s, j) => (j === i ? next : s)))}
              remove={() => remove(step.name)}
              all={all}
              onCatalog={onCatalog}
            >
              {extra?.step === step.name && extra.node}
            </StepCard>
          ))}
        </ol>
      </div>
    </StepUnit.Provider>
  );
}
