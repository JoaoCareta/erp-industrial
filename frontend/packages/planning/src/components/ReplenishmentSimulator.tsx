import React, { useState } from "react";
import type { components } from "@erp/shared/api/schema";
import { loaded, useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { planningPaths, type ReplenishmentResult } from "../api";
import { accountText, decisionText, type ReplenishmentQuery } from "../domain/replenishment";
import { ReplenishmentForm } from "./ReplenishmentForm";

type Asked = ReplenishmentQuery & { path: string };

/** A decisão em destaque e, embaixo, a conta que a explica. */
function Result({ value, asked }: Readonly<{ value: ReplenishmentResult; asked: Asked }>) {
  return (
    <output className="replenishment-result" data-reorder={value.reorder || undefined}>
      <strong>{decisionText(value, asked)}</strong>
      <span>{accountText(value, asked)}</span>
    </output>
  );
}

/** Simula a reposição em um período editável, do domingo até hoje no calendário da fábrica. */
export function ReplenishmentSimulator() {
  const api = useApi();
  const materials = useRead<components["schemas"]["InventoryMaterial"][]>(api, planningPaths.stockMaterials);
  const [asked, setAsked] = useState<Asked | null>(null);
  const result = useRead<ReplenishmentResult>(api, asked?.path ?? null);
  // A recusa do servidor vale para o período simulado: mudar uma data a tira e a marca das datas sai.
  const [edited, setEdited] = useState(false);
  return (
    <section>
      <h2>Reposição de matéria-prima</h2>
      <p>Compare o saldo de um material com o consumo de um período ou com um limite seu.</p>
      <ReplenishmentForm
        materials={loaded(materials.value) ?? []}
        refused={edited ? null : result.refusal}
        edited={() => setEdited(true)}
        simulate={(query) => {
          setEdited(false);
          setAsked({
            path: planningPaths.replenishment(query),
            basis: query.get("basis") ?? "",
            threshold: query.get("threshold"),
          });
        }}
      />
      {materials.value === "error" && (
        <ReadError retry={materials.reload} message="Não foi possível carregar a lista de materiais." />
      )}
      {result.value === "error" && result.refusal === null && (
        <ReadError retry={result.reload} message="Não foi possível simular a reposição." />
      )}
      {asked && result.value && result.value !== "error" && <Result value={result.value} asked={asked} />}
    </section>
  );
}
