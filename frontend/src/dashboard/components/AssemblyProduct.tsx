import React from "react";
import { kits } from "../../shared/format/quantity";
import { routes } from "../../shared/navigation/routes";
import { useNavigate } from "../../shared/session/PlantSession";
import { isFinalAssembly, partColor } from "../domain/indicators";

export type AssemblyCapacity = {
  productId: string;
  productName: string;
  version: number;
  kits: number;
  limitingParts: string[];
};

function LimitingPart({ name }: Readonly<{ name: string }>) {
  if (isFinalAssembly(name))
    return (
      <li className="assembly-final">
        <svg
          aria-hidden="true"
          focusable="false"
          viewBox="0 0 16 16"
          fill="none"
          stroke="currentColor"
          strokeWidth="1.4"
          strokeLinejoin="round"
          strokeLinecap="round"
        >
          <path d="m8 2 6 3.2L8 8.4 2 5.2 8 2ZM2 8l6 3.2L14 8M2 11l6 3.2 6-3.2" />
        </svg>
        Montagem final
      </li>
    );
  return <li data-color={partColor(name)}>{name}</li>;
}

export function AssemblyProduct({ row }: Readonly<{ row: AssemblyCapacity }>) {
  const navigate = useNavigate();
  const product = row.productName + " · V" + row.version;
  return (
    <fieldset className="assembly-entry" aria-label={product}>
      <div className="assembly-product">
        <div className="assembly-product-name">
          <button onClick={() => navigate(routes.planningSheet(row.productId, row.version))}>{product}</button>
        </div>
        <span className="assembly-kits">{kits(row.kits)}</span>
      </div>
      <h4>
        Componentes limitantes <span>· {row.limitingParts.length}</span>
      </h4>
      {row.limitingParts.length > 0 && (
        <ul className="assembly-tags" aria-label="Componentes limitantes">
          {row.limitingParts.map((name, index) => (
            <LimitingPart key={name + "|" + index} name={name} />
          ))}
        </ul>
      )}
    </fieldset>
  );
}
