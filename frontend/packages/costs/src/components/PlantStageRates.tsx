import React, { useState, type RefObject } from "react";
import { ApiError, refusalDetail, type ApiClient } from "@erp/shared/api/http";
import { moneyText, moneyValue } from "@erp/shared/format/money";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { formText } from "@erp/shared/ui/forms";
import { ReadError } from "@erp/shared/ui/ReadError";
import { costPaths, saveStageRates } from "../api";
import { asUnits, limitRefusal, type InputRefusals } from "../domain/pricing";
import { stageFields, type Rates, type StageField } from "../domain/stages";
import { CostField } from "./CostField";
import { focusFirst } from "./focusFirst";

/** O que mudou, por campo (`r0`, `r1`…): o valor e as grafias da etapa que ainda não o têm. */
type Changes = Record<string, { rate: string; names: string[] }>;
/** O retorno de salvar: a confirmação, ou a recusa. [refusals]: o motivo de cada etapa, sob o campo dela. */
type Outcome = { ok: boolean; text?: string; refusals: InputRefusals };

const RATES_FALLBACK = "Não foi possível salvar o R$/hora. Confira os valores e tente novamente.";

const ratesOf = (changes: Changes): Rates =>
  Object.fromEntries(Object.values(changes).flatMap(({ rate, names }) => names.map((name) => [name, rate])));

/**
 * Grava as taxas que mudaram ([changes]) e devolve o que a tela diz. O R$/hora acima do teto do servidor (o do preço
 * unitário) para antes de enviar; a recusa do servidor vem com o motivo dele.
 */
async function saveRates(api: ApiClient, changes: Changes): Promise<Outcome> {
  const fields = Object.keys(changes);
  if (!fields.length) return { ok: true, text: "Nenhum R$/hora alterado.", refusals: {} };
  const over = Object.entries(changes).flatMap(([field, { rate }]) => (asUnits(rate) === null ? field : []));
  if (over.length)
    return { ok: false, refusals: Object.fromEntries(over.map((field) => [field, limitRefusal(false)])) };
  try {
    await saveStageRates(api, ratesOf(changes));
    return { ok: true, text: "R$/hora das etapas salvo para a fábrica.", refusals: {} };
  } catch (error) {
    const text = error instanceof ApiError ? refusalDetail(error, RATES_FALLBACK) : RATES_FALLBACK;
    // Com uma etapa só, o motivo é dela; com várias, o servidor não aponta qual.
    const [only, ...others] = fields;
    return only && !others.length ? { ok: false, refusals: { [only]: text } } : { ok: false, text, refusals: {} };
  }
}

/** Os campos preenchidos que mudaram, na ordem de [stages]; a etapa vai em toda grafia dela que tenha outro valor ou nenhum. */
function changedRates(form: HTMLFormElement, stages: StageField[], saved: Rates): Changes {
  const data = new FormData(form);
  const entries = stages.map(({ names }, i) => {
    const rate = moneyValue(formText(data, "r" + i));
    const stale = names.filter((name) => saved[name] === undefined || Number(rate) !== Number(saved[name]));
    return ["r" + i, { rate, names: rate === "" ? [] : stale }] as const;
  });
  return Object.fromEntries(entries.filter(([, { names }]) => names.length));
}

type Props = {
  /** O bloco que o custo do produto abre em "Alterar para a fábrica". */
  disclosure: RefObject<HTMLDetailsElement | null>;
  onSaved: () => void;
};

/**
 * O único lugar que grava o R$/hora: cada etapa das fichas vigentes (kit, peça e produto intermediário), também a que nenhum kit usa,
 * num campo por nome. Salva só as etapas preenchidas que mudaram; só para quem configura Custos. [onSaved] avisa o custo do produto aberto.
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
  const fields = stageFields(
    [...stages.value].sort((a, b) => a.localeCompare(b, "pt-BR")),
    rates,
  );
  async function save(form: HTMLFormElement) {
    const changed = changedRates(form, fields, rates);
    setOutcome(null);
    const next = await saveRates(api, changed);
    setOutcome(next);
    focusFirst(form, next.refusals);
    if (next.ok && Object.keys(changed).length) {
      // O salvo vale na hora: um segundo clique antes de uma nova leitura não reenvia o mesmo valor.
      saved.setValue({ ...rates, ...ratesOf(changed) });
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
        <p>{fields.length ? "Vale para todos os produtos." : "Nenhuma ficha publicada tem etapa."}</p>
        {/* O botão ao lado do último campo, com o topo no topo do campo e não no do rótulo (U1, 11/12/2026). */}
        <div className="cost-fields">
          {fields.map(({ names, label, rate }, i) => (
            <CostField
              key={`${names[0]}|${rate}`}
              label={label + " (R$/hora)"}
              name={"r" + i}
              error={outcome?.refusals["r" + i]}
              defaultValue={rate ? moneyText(rate) : ""}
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
