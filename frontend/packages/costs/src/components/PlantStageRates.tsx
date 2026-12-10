import React, { useState } from "react";
import { moneyText, moneyValue } from "@erp/shared/format/money";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { formText } from "@erp/shared/ui/forms";
import { ReadError } from "@erp/shared/ui/ReadError";
import { costPaths, saveStageRates } from "../api";

type Outcome = "saved" | "unchanged" | "failed" | null;

const outcomes = {
  saved: <output>R$/hora das etapas salvo para a fábrica.</output>,
  unchanged: <output>Nenhum R$/hora alterado.</output>,
  failed: <p role="alert">Não foi possível salvar o R$/hora. Confira os valores e tente novamente.</p>,
};

/** As taxas preenchidas (campos `r0`, `r1`…, na ordem de [names]) que mudaram, por etapa, como o servidor as recebe. */
export function changedRates(form: HTMLFormElement, names: string[], saved: Record<string, string>) {
  const data = new FormData(form);
  return Object.fromEntries(
    names
      .map((name, i) => [name, moneyValue(formText(data, "r" + i))])
      .filter(([name, rate]) => rate !== "" && (saved[name] === undefined || Number(rate) !== Number(saved[name]))),
  );
}

/**
 * O R$/hora de cada etapa das fichas vigentes (kit, peça e subproduto) num lugar só, também a da peça ou do subproduto que
 * nenhum kit usa, cujo custo calculado depende dela. Salva só as etapas preenchidas que mudaram; só para quem configura Custos.
 * Uma nova [revision] (o R$/hora salvo no custo do produto) relê as taxas, e o campo de cada taxa que mudou volta com ela;
 * [onSaved] avisa o custo do produto aberto, que relê as dele.
 */
export function PlantStageRates({ revision, onSaved }: Readonly<{ revision: number; onSaved?: () => void }>) {
  const api = useApi();
  const stages = useRead<string[]>(api, costPaths.allStages);
  const saved = useRead<Record<string, string>>(api, costPaths.stageRates, revision);
  const [outcome, setOutcome] = useState<Outcome>(null);
  if (stages.value === "error" || saved.value === "error") {
    const retry = () => {
      stages.reload();
      saved.reload();
    };
    return <ReadError retry={retry} message="Não foi possível carregar as etapas." />;
  }
  if (!stages.value || !saved.value) return <p>Consultando etapas…</p>;
  const rates = saved.value;
  const names = [...stages.value].sort((a, b) => a.localeCompare(b, "pt-BR"));
  async function save(form: HTMLFormElement) {
    const changed = changedRates(form, names, rates);
    setOutcome(null);
    if (!Object.keys(changed).length) return setOutcome("unchanged");
    try {
      await saveStageRates(api, changed);
      // O salvo vale na hora: um segundo clique antes de uma nova leitura não reenvia o mesmo valor.
      saved.setValue({ ...rates, ...changed });
      setOutcome("saved");
      onSaved?.();
    } catch {
      setOutcome("failed");
    }
  }
  return (
    <details>
      <summary>R$/hora das etapas</summary>
      <form
        aria-label="R$/hora das etapas"
        onSubmit={(e) => {
          e.preventDefault();
          void save(e.currentTarget);
        }}
      >
        {!names.length && <p>Nenhuma ficha publicada tem etapa.</p>}
        {names.map((name, i) => (
          <label key={name}>
            {name} (R$/hora)
            <AmountInput key={rates[name]} name={"r" + i} defaultValue={rates[name] ? moneyText(rates[name]) : ""} />
          </label>
        ))}
        <button type="submit">Salvar R$/hora das etapas</button>
        {outcome && outcomes[outcome]}
      </form>
    </details>
  );
}
