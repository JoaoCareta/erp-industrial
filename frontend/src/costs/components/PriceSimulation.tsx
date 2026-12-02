import React, { useState } from "react";
import { useRead } from "../../shared/reads/useRead";
import { useApi } from "../../shared/session/PlantSession";
import { ReadError } from "../../shared/ui/ReadError";
import { costPaths, type CostedProduct } from "../api";
import { SimulationForm } from "./SimulationForm";

/** Simulação de preço por kit sobre uma versão publicada da ficha. */
export function PriceSimulation() {
  const api = useApi();
  const products = useRead<CostedProduct[]>(api, costPaths.products);
  const [selection, setSelection] = useState("");
  const [product, version] = selection.split("|");
  return (
    <>
      {products.value === "error" ? (
        <ReadError retry={products.reload} message="Não foi possível carregar os dados da produção." />
      ) : (
        <label>
          Produto e versão
          <select value={selection} onChange={(e) => setSelection(e.target.value)}>
            <option value="">Selecione</option>
            {products.value?.map((p) => (
              <option key={p.productId + p.version} value={p.productId + "|" + p.version}>
                {p.name} · V{p.version}
              </option>
            ))}
          </select>
        </label>
      )}
      {selection && <SimulationForm key={selection} productId={product} version={version} />}
    </>
  );
}
