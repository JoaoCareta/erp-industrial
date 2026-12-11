import React, { useState } from "react";
import { ApiError, refusalDetail, type ApiClient } from "@erp/shared/api/http";
import { currency, moneyText, moneyValue, UNIT_PRICE_CENTS } from "@erp/shared/format/money";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { formText } from "@erp/shared/ui/forms";
import { ReadError } from "@erp/shared/ui/ReadError";
import { costPaths, saveStageRates } from "../api";
import { asUnits } from "../domain/pricing";

/** O retorno de Salvar R$/hora: a confirmação, ou a recusa com as etapas a marcar. */
export type RatesOutcome = { ok: true; text: string } | { ok: false; text: string; stages: string[] } | null;

const RATES_FALLBACK = "Não foi possível salvar o R$/hora. Confira os valores e tente novamente.";

/**
 * Grava as taxas que mudaram ([changed]) e devolve o que a tela diz. O R$/hora acima do teto do servidor (o do preço
 * unitário) para antes de enviar; a recusa do servidor vem com o motivo dele e marca as etapas enviadas.
 */
export async function saveRates(api: ApiClient, changed: Record<string, string>, saved: string): Promise<RatesOutcome> {
  if (!Object.keys(changed).length) return { ok: true, text: "Nenhum R$/hora alterado." };
  const over = Object.keys(changed).find((stage) => asUnits(changed[stage]) === null);
  if (over !== undefined)
    return {
      ok: false,
      stages: [over],
      text: "Informe o R$/hora de " + over + " de até " + currency(UNIT_PRICE_CENTS) + ".",
    };
  try {
    await saveStageRates(api, changed);
    return { ok: true, text: saved };
  } catch (error) {
    const text = error instanceof ApiError ? refusalDetail(error, RATES_FALLBACK) : RATES_FALLBACK;
    return { ok: false, stages: Object.keys(changed), text };
  }
}

export const refusedStage = (outcome: RatesOutcome, stage: string) =>
  outcome?.ok === false && outcome.stages.includes(stage);

export function RatesLine({ outcome }: Readonly<{ outcome: RatesOutcome }>) {
  if (!outcome) return null;
  return outcome.ok ? <output>{outcome.text}</output> : <p role="alert">{outcome.text}</p>;
}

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
  const [outcome, setOutcome] = useState<RatesOutcome>(null);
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
    const outcome = await saveRates(api, changed, "R$/hora das etapas salvo para a fábrica.");
    setOutcome(outcome);
    if (outcome?.ok && Object.keys(changed).length) {
      // O salvo vale na hora: um segundo clique antes de uma nova leitura não reenvia o mesmo valor.
      saved.setValue({ ...rates, ...changed });
      onSaved?.();
    }
  }
  return (
    <details>
      <summary>R$/hora das etapas</summary>
      <form
        aria-label="R$/hora das etapas"
        // Mudar um valor começa outra ação: a recusa e a marca do campo saem.
        onChange={() => setOutcome(null)}
        onSubmit={(e) => {
          e.preventDefault();
          void save(e.currentTarget);
        }}
      >
        {!names.length && <p>Nenhuma ficha publicada tem etapa.</p>}
        {/* O botão ao lado do último campo, com o topo no topo do campo e não no do rótulo (U1, 11/12/2026). */}
        <div className="row pricing-fields">
          {names.map((name, i) => (
            <label key={name}>
              {name} (R$/hora)
              <AmountInput
                key={rates[name]}
                name={"r" + i}
                aria-invalid={refusedStage(outcome, name)}
                defaultValue={rates[name] ? moneyText(rates[name]) : ""}
              />
            </label>
          ))}
          <button type="submit">Salvar R$/hora das etapas</button>
        </div>
        <RatesLine outcome={outcome} />
      </form>
    </details>
  );
}
