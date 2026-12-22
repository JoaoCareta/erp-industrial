import React, { useRef, useState } from "react";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { goTo } from "@erp/shared/ui/goTo";
import { ReadError } from "@erp/shared/ui/ReadError";
import { costPaths, type CostedProduct } from "../api";
import type { PreparedSale } from "../domain/pricing";
import { PlantStageRates } from "./PlantStageRates";
import { ProductSheet } from "./ProductSheet";
import "../costs.css";

export type PriceSimulationProps = {
  /** Configura canais, taxas e referências. O shell decide pela permissão da unidade. */
  canManage?: boolean;
  /** Calcula o custo por unidade; sem ela a ficha mostra só o roteiro. */
  canSimulate?: boolean;
  /** Leva a negociação para o registro de venda. Ausente, o botão não aparece. */
  onPrepareSale?: (draft: PreparedSale) => void;
};

const keyOf = (p: CostedProduct) => p.productId + "|" + p.version;

/** Ficha de custo e preços por canal de uma versão publicada do produto. */
export function PriceSimulation({
  canManage = false,
  canSimulate = true,
  onPrepareSale,
}: Readonly<PriceSimulationProps>) {
  const api = useApi();
  const products = useRead<CostedProduct[]>(api, costPaths.products);
  const [selection, setSelection] = useState("");
  // Cada R$/hora salvo na fábrica: o custo do produto aberto relê as taxas.
  const [ratesSaved, setRatesSaved] = useState(0);
  const factoryRates = useRef<HTMLDetailsElement>(null);
  const managesRates = canManage && canSimulate;
  function openRates() {
    if (!factoryRates.current) return;
    factoryRates.current.open = true;
    goTo(factoryRates.current.querySelector("summary"));
  }
  const product = Array.isArray(products.value) ? products.value.find((p) => keyOf(p) === selection) : undefined;
  return (
    <div className="cost-ficha">
      {products.value === "error" ? (
        <ReadError message="Não foi possível carregar os produtos." retry={products.reload} />
      ) : (
        <label>
          Produto e versão{" "}
          <select value={selection} onChange={(e) => setSelection(e.target.value)}>
            <option value="">Selecione</option>
            {products.value?.map((p) => (
              <option key={keyOf(p)} value={keyOf(p)}>
                {p.name} · V{p.version}
              </option>
            ))}
          </select>
        </label>
      )}
      <ProductSheet
        key={selection}
        product={product}
        canManage={canManage}
        canSimulate={canSimulate}
        onPrepareSale={onPrepareSale}
        ratesRevision={ratesSaved}
        openRates={managesRates ? openRates : undefined}
      />
      {managesRates && <PlantStageRates disclosure={factoryRates} onSaved={() => setRatesSaved((n) => n + 1)} />}
    </div>
  );
}
