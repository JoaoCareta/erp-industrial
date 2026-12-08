import React, { useContext, useRef, useState } from "react";
import { standardSteps, stepChoices, STEP_NAME_MAX } from "../domain/sheet";
import { SectorSteps } from "./SectorSteps";

/** Inclui a etapa respeitando a ordem da lista de escolhas. */
function insertStep(steps: string[], choices: string[], step: string): string[] {
  const rank = choices.indexOf(step);
  const index = steps.findIndex((s) => choices.indexOf(s) > rank);
  const next = [...steps];
  next.splice(index < 0 ? next.length : index, 0, step);
  return next;
}

/** Etapa digitada; Enter inclui sem enviar a ficha. */
function NewStep({ add }: Readonly<{ add: (step: string) => void }>) {
  const [name, setName] = useState("");
  const include = () => {
    const step = name.normalize("NFKC").replaceAll(/\s+/g, " ").trim();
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

type Props = { steps: string[]; update: (steps: string[]) => void; title?: string };

export function RouteEditor({ steps, update, title = "Etapas da peça" }: Readonly<Props>) {
  const sectors = useContext(SectorSteps);
  // As etapas gravadas entram uma vez: desmarcar uma etapa antiga não a tira da lista.
  const [saved] = useState(steps);
  const [added, setAdded] = useState<string[]>([]);
  const choices = stepChoices(standardSteps, sectors, saved, added);
  function add(step: string) {
    const known = choices.find((c) => c.toLocaleLowerCase("pt-BR") === step.toLocaleLowerCase("pt-BR"));
    if (!known) setAdded([...added, step]);
    const choice = known ?? step;
    if (!steps.includes(choice)) update(insertStep(steps, [...choices, step], choice));
  }
  const dragged = useRef<number | null>(null);
  function move(from: number, to: number) {
    if (to < 0 || to >= steps.length || from === to) return;
    const next = [...steps];
    next.splice(to, 0, next.splice(from, 1)[0]);
    update(next);
  }
  return (
    <div className="route-editor">
      <strong>{title}</strong>
      <div className="route-choices">
        {choices.map((step) => (
          <label key={step}>
            <input
              type="checkbox"
              checked={steps.includes(step)}
              onChange={(event) =>
                update(event.target.checked ? insertStep(steps, choices, step) : steps.filter((s) => s !== step))
              }
            />
            {step}
          </label>
        ))}
      </div>
      <NewStep add={add} />
      <p>Com o nome de um setor, a etapa aparece para a equipe dele no painel.</p>
      <strong>Prévia do roteiro</strong>
      <p>Arraste as etapas para alterar a ordem.</p>
      <ul className="route-preview" aria-label="Prévia do roteiro">
        {steps.map((step, i) => (
          <li key={step}>
            <button
              type="button"
              aria-label={step}
              draggable
              onDragStart={(event) => {
                dragged.current = i;
                event.dataTransfer.setData("text/plain", step);
              }}
              onDragOver={(event) => event.preventDefault()}
              onDrop={(event) => {
                event.preventDefault();
                if (dragged.current !== null) move(dragged.current, i);
                dragged.current = null;
              }}
              onDragEnd={() => {
                dragged.current = null;
              }}
              onKeyDown={(event) => {
                if (!["ArrowLeft", "ArrowRight"].includes(event.key)) return;
                event.preventDefault();
                move(i, i + (event.key === "ArrowLeft" ? -1 : 1));
              }}
              title="Arraste ou use as setas do teclado"
            >
              {step}
            </button>
          </li>
        ))}
      </ul>
    </div>
  );
}
