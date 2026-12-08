import React, { useContext, type ButtonHTMLAttributes, type ReactNode } from "react";
import type { Catalog, Kind } from "../domain/catalog";
import type { RouteStep } from "../domain/sheet";
import { SectorSteps } from "./SectorSteps";
import { StepParameters } from "./StepParameters";

type Props = {
  step: RouteStep;
  /** Alça de arrastar e das setas, montada pelo roteiro que sabe a posição da etapa. */
  handle: ButtonHTMLAttributes<HTMLButtonElement>;
  update: (step: RouteStep) => void;
  remove: () => void;
  all: Catalog;
  onCatalog: (kind: Kind) => void;
  children?: ReactNode;
};

/** Cartão de uma etapa: setor que a executa, parâmetros e exclusão. Etapa sem setor não publica. */
export function StepCard({ step, handle, update, remove, all, onCatalog, children }: Readonly<Props>) {
  const sectors = useContext(SectorSteps);
  return (
    <li>
      <fieldset className="route-step">
        <legend>
          <button type="button" title="Arraste ou use as setas do teclado" {...handle}>
            {step.name}
          </button>
        </legend>
        <label>
          Setor{" "}
          <select value={step.sectorId ?? ""} onChange={(e) => update({ ...step, sectorId: e.target.value || null })}>
            <option value="">Escolha o setor</option>
            {step.sectorId && !sectors.some((sector) => sector.id === step.sectorId) && (
              <option value={step.sectorId}>{step.sectorId} (fora da lista)</option>
            )}
            {sectors.map((sector) => (
              <option key={sector.id} value={sector.id}>
                {sector.name}
              </option>
            ))}
          </select>
        </label>
        {children}
        <StepParameters
          parameters={step.parameters ?? []}
          update={(parameters) => update({ ...step, parameters })}
          all={all}
          onCatalog={onCatalog}
        />
        <button type="button" onClick={remove}>
          Excluir etapa
        </button>
      </fieldset>
    </li>
  );
}
