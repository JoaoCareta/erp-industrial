import React, { useContext, type ButtonHTMLAttributes, type ReactNode } from "react";
import type { Catalog, Kind } from "../domain/catalog";
import { withSector } from "../domain/sectorFields";
import type { RouteStep } from "../domain/sheet";
import { OutsideParameters } from "./OutsideParameters";
import { SectorFields } from "./SectorFields";
import { SectorSteps } from "./SectorSteps";

type Props = {
  step: RouteStep;
  /** Alça de arrastar e das setas, montada pelo roteiro que sabe a posição da etapa. */
  handle: ButtonHTMLAttributes<HTMLButtonElement>;
  update: (step: RouteStep) => void;
  remove: () => void;
  all: Catalog;
  onCatalog: (kind: Kind) => void;
  /** O bloco do corte, na etapa de corte. */
  children?: ReactNode;
};

/**
 * Cartão de uma etapa: o setor que a executa e os campos que esse setor cadastrou; o que está gravado e o setor não tem
 * fica em "Fora do setor". Etapa sem setor não publica.
 */
export function StepCard({ step, handle, update, remove, all, onCatalog, children }: Readonly<Props>) {
  const sectors = useContext(SectorSteps);
  const sector = sectors.find((s) => s.id === step.sectorId);
  return (
    <li>
      <fieldset className="route-step">
        <legend>
          <button type="button" title="Arraste ou use as setas ↑ e ↓ do teclado para mudar a ordem" {...handle}>
            {step.name}
          </button>
        </legend>
        <button type="button" className="step-remove" onClick={remove}>
          Excluir etapa
        </button>
        <label>
          Setor{" "}
          <select
            value={step.sectorId ?? ""}
            onChange={(e) => update(withSector(step, e.target.value || null, sectors))}
          >
            <option value="">Escolha o setor</option>
            {step.sectorId && !sector && <option value={step.sectorId}>{step.sectorId} (fora da lista)</option>}
            {sectors.map((s) => (
              <option key={s.id} value={s.id}>
                {s.name}
              </option>
            ))}
          </select>
        </label>
        <SectorFields step={step} sector={sector} update={update} all={all} onCatalog={onCatalog}>
          {children}
        </SectorFields>
        <OutsideParameters step={step} sector={sector} update={update} all={all} />
      </fieldset>
    </li>
  );
}
