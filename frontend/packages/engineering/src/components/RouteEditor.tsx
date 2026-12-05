import React, { useRef, useState } from "react";
import { standardSteps } from "../domain/sheet";

/** Inclui a etapa respeitando a ordem da lista de escolhas. */
function insertStep(steps: string[], choices: string[], step: string): string[] {
  const rank = choices.indexOf(step);
  const index = steps.findIndex((s) => choices.indexOf(s) > rank);
  const next = [...steps];
  next.splice(index < 0 ? next.length : index, 0, step);
  return next;
}

export function RouteEditor({ steps, update }: Readonly<{ steps: string[]; update: (steps: string[]) => void }>) {
  const [choices] = useState(() => Array.from(new Set([...standardSteps, ...steps])));
  const dragged = useRef<number | null>(null);
  function move(from: number, to: number) {
    if (to < 0 || to >= steps.length || from === to) return;
    const next = [...steps];
    next.splice(to, 0, next.splice(from, 1)[0]);
    update(next);
  }
  return (
    <div className="route-editor">
      <strong>Etapas da peça</strong>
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
