import React, { useState, type RefObject } from "react";
import { ApiError, refusalDetail, type ApiClient } from "@erp/shared/api/http";
import { moneyText, moneyValue } from "@erp/shared/format/money";
import { stageName } from "@erp/shared/navigation/routes";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { formText } from "@erp/shared/ui/forms";
import { ReadError } from "@erp/shared/ui/ReadError";
import { costPaths, saveStageRates } from "../api";
import { asUnits, limitRefusal } from "../domain/pricing";
import { CostField } from "./CostField";
import { focusFirst } from "./focusFirst";

type Rates = Record<string, string>;
/** O retorno de salvar: a confirmação, ou a recusa. [stages]: o motivo de cada etapa, sob o campo dela. */
type Outcome = { ok: boolean; text?: string; stages: Rates };

const RATES_FALLBACK = "Não foi possível salvar o R$/hora. Confira os valores e tente novamente.";

/**
 * Grava as taxas que mudaram ([changed]) e devolve o que a tela diz. O R$/hora acima do teto do servidor (o do preço
 * unitário) para antes de enviar; a recusa do servidor vem com o motivo dele.
 */
async function saveRates(api: ApiClient, changed: Rates): Promise<Outcome> {
  const names = Object.keys(changed);
  if (!names.length) return { ok: true, text: "Nenhum R$/hora alterado.", stages: {} };
  const over = names.filter((name) => asUnits(changed[name]) === null);
  if (over.length) return { ok: false, stages: Object.fromEntries(over.map((name) => [name, limitRefusal(false)])) };
  try {
    await saveStageRates(api, changed);
    return { ok: true, text: "R$/hora das etapas salvo para a fábrica.", stages: {} };
  } catch (error) {
    const text = error instanceof ApiError ? refusalDetail(error, RATES_FALLBACK) : RATES_FALLBACK;
    // Com uma etapa só, o motivo é dela; com várias, o servidor não aponta qual.
    return names.length === 1 ? { ok: false, stages: { [names[0]]: text } } : { ok: false, text, stages: {} };
  }
}

/** As taxas preenchidas (campos `r0`, `r1`…, na ordem de [names]) que mudaram, por etapa, como o servidor as recebe. */
function changedRates(form: HTMLFormElement, names: string[], saved: Rates) {
  const data = new FormData(form);
  return Object.fromEntries(
    names
      .map((name, i) => [name, moneyValue(formText(data, "r" + i))])
      .filter(([name, rate]) => rate !== "" && (saved[name] === undefined || Number(rate) !== Number(saved[name]))),
  );
}

type Props = {
  /** O bloco que o custo do produto abre em "Alterar para a fábrica". */
  disclosure: RefObject<HTMLDetailsElement | null>;
  onSaved: () => void;
};

/**
 * O único lugar que grava o R$/hora: cada etapa das fichas vigentes (kit, peça e subproduto), também a que nenhum kit usa.
 * Salva só as etapas preenchidas que mudaram; só para quem configura Custos. [onSaved] avisa o custo do produto aberto.
 */
export function PlantStageRates({ disclosure, onSaved }: Readonly<Props>) {
  const api = useApi();
  const stages = useRead<string[]>(api, costPaths.allStages);
  const saved = useRead<Rates>(api, costPaths.stageRates);
  const [outcome, setOutcome] = useState<Outcome | null>(null);
  if (stages.value === "error" || saved.value === "error") {
    const retry = () => {
      stages.reload();
      saved.reload();
    };
    return <ReadError retry={retry} message="Não foi possível carregar o R$/hora das etapas." />;
  }
  if (!stages.value || !saved.value) return <p>Consultando etapas…</p>;
  const rates = saved.value;
  const names = [...stages.value].sort((a, b) => a.localeCompare(b, "pt-BR"));
  async function save(form: HTMLFormElement) {
    const changed = changedRates(form, names, rates);
    setOutcome(null);
    const next = await saveRates(api, changed);
    setOutcome(next);
    focusFirst(
      form,
      Object.fromEntries(Object.entries(next.stages).map(([name, text]) => ["r" + names.indexOf(name), text])),
    );
    if (next.ok && Object.keys(changed).length) {
      // O salvo vale na hora: um segundo clique antes de uma nova leitura não reenvia o mesmo valor.
      saved.setValue({ ...rates, ...changed });
      onSaved();
    }
  }
  return (
    <details className="action-disclosure" ref={disclosure}>
      <summary>R$/hora das etapas</summary>
      <form
        aria-label="R$/hora das etapas"
        noValidate
        // Mudar um valor começa outra ação: a recusa e a marca do campo saem.
        onChange={() => setOutcome(null)}
        onSubmit={(e) => {
          e.preventDefault();
          void save(e.currentTarget);
        }}
      >
        <p>{names.length ? "Vale para todos os produtos." : "Nenhuma ficha publicada tem etapa."}</p>
        {/* O botão ao lado do último campo, com o topo no topo do campo e não no do rótulo (U1, 11/12/2026). */}
        <div className="cost-fields">
          {names.map((name, i) => (
            <CostField
              key={name + "|" + rates[name]}
              label={stageName(name) + " (R$/hora)"}
              name={"r" + i}
              error={outcome?.stages[name]}
              defaultValue={rates[name] ? moneyText(rates[name]) : ""}
            />
          ))}
          <div>
            <button type="submit" value="save">
              Salvar R$/hora das etapas
            </button>
          </div>
        </div>
        {outcome?.text && (outcome.ok ? <output>{outcome.text}</output> : <p role="alert">{outcome.text}</p>)}
      </form>
    </details>
  );
}
