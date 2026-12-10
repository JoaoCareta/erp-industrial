import React, { useRef, useState } from "react";
import { moneyText, moneyValue } from "@erp/shared/format/money";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { ReadError } from "@erp/shared/ui/ReadError";
import { costPaths, saveStageRates, simulate, type CostedProduct, type Quote } from "../api";
import { formText } from "@erp/shared/ui/forms";
import type { CostInputs } from "../domain/pricing";
import { QuoteMemory } from "./QuoteMemory";

/** O custo calculado e os parâmetros que o geraram, reaproveitados na sugestão de preço por margem. */
export type Costing = { quote: Quote; inputs: CostInputs };

function useStages(product: CostedProduct) {
  return useRead<string[]>(useApi(), costPaths.stages(product.productId, String(product.version)));
}

const routeError = "Não foi possível carregar o roteiro.";

export function ProductRoute({ product }: Readonly<{ product: CostedProduct }>) {
  const stages = useStages(product);
  if (stages.value === "error") return <ReadError retry={stages.reload} message={routeError} />;
  if (!stages.value) return <p>Consultando roteiro…</p>;
  return (
    <section>
      <h3>Roteiro do produto</h3>
      <ol>
        {stages.value.map((stage) => (
          <li key={stage}>{stage}</li>
        ))}
      </ol>
    </section>
  );
}

function inputsOf(form: HTMLFormElement, stages: string[]): CostInputs {
  const data = new FormData(form);
  return {
    method: formText(data, "method"),
    external: moneyValue(formText(data, "external")),
    stages: stages.map((name, i) => ({ name, rate: moneyValue(formText(data, "r" + i)) })),
  };
}

/** O valor do botão Salvar R$/hora: o envio por ele grava as taxas; o Enter e o Calcular custo calculam o custo. */
const SAVE_RATES = "rates";

/**
 * Salvar R$/hora envia o formulário, como o Calcular custo: o que foi salvo não fica como informação não salva da tela. Só
 * para quem configura Custos e vê os custos.
 */
function SaveRates({ shown, saved }: Readonly<{ shown: boolean; saved: boolean | null }>) {
  if (!shown) return null;
  return (
    <>
      <button type="submit" value={SAVE_RATES}>
        Salvar R$/hora
      </button>
      {saved === true && <output>R$/hora salvo para a fábrica.</output>}
      {saved === false && <p role="alert">Não foi possível salvar o R$/hora. Confira os valores e tente novamente.</p>}
    </>
  );
}

type Props = {
  product: CostedProduct;
  quote: Quote | null;
  onCost: (value: Costing | null) => void;
  /** Configura Custos: só assim o R$/hora pode ser salvo na fábrica. */
  canManage: boolean;
  /** Avisa que o R$/hora da fábrica mudou, para a lista de etapas reler. */
  onRatesSaved?: () => void;
};

/**
 * Qualquer alteração descarta o custo anterior. Calcular nunca grava: o R$/hora é configuração da gestão, salvo por
 * quem configura Custos, e volta preenchido em qualquer produto com a mesma etapa.
 */
export function CostForm({ product, quote, onCost, canManage, onRatesSaved }: Readonly<Props>) {
  const api = useApi();
  const stages = useStages(product);
  // Sem custos visíveis o servidor não devolve nem aceita taxas: a simulação segue sem gravar.
  const keepsRates = product.visibleFields?.costs !== false;
  const saved = useRead<Record<string, string>>(api, keepsRates ? costPaths.stageRates : null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(false);
  const [ratesSaved, setRatesSaved] = useState<boolean | null>(null);
  const revision = useRef(0);
  if (stages.value === "error") return <ReadError retry={stages.reload} message={routeError} />;
  if (!stages.value || (keepsRates && saved.value === null)) return <p>Consultando roteiro…</p>;
  const names = stages.value;
  // Uma falha ao ler as taxas gravadas só deixa os campos vazios, como antes.
  const rates = saved.value && saved.value !== "error" ? saved.value : {};
  async function submit(form: HTMLFormElement) {
    const inputs = inputsOf(form, names);
    const current = revision.current;
    setBusy(true);
    setError(false);
    onCost(null);
    try {
      const value = await simulate(api, product.productId, String(product.version), inputs);
      if (current === revision.current) onCost({ inputs, quote: value });
    } catch {
      setError(true);
    } finally {
      setBusy(false);
    }
  }
  async function saveRates(form: HTMLFormElement) {
    const inputs = inputsOf(form, names);
    setRatesSaved(null);
    try {
      await saveStageRates(api, Object.fromEntries(inputs.stages.map((s) => [s.name, s.rate])));
      setRatesSaved(true);
      onRatesSaved?.();
    } catch {
      setRatesSaved(false);
    }
  }
  return (
    <>
      <form
        onChange={() => {
          revision.current++;
          onCost(null);
          setError(false);
        }}
        onSubmit={(e) => {
          e.preventDefault();
          const by = (e.nativeEvent as SubmitEvent).submitter;
          if (by instanceof HTMLButtonElement && by.value === SAVE_RATES) void saveRates(e.currentTarget);
          else void submit(e.currentTarget);
        }}
      >
        <fieldset disabled={busy}>
          <legend>Custo por kit</legend>
          <label>
            Custo dos materiais{" "}
            <select name="method">
              <option value="average">Média ponderada</option>
              <option value="last">Última compra</option>
            </select>
          </label>
          {names.map((name, i) => (
            <fieldset key={name}>
              <legend>{name}</legend>
              <label>
                R$/hora em {name}
                <AmountInput name={"r" + i} required defaultValue={rates[name] ? moneyText(rates[name]) : ""} />
              </label>
            </fieldset>
          ))}
          <div className="row pricing-fields">
            <label>
              Serviço externo por kit (R$)
              <AmountInput name="external" defaultValue="0" required />
            </label>
            <button type="submit">Calcular custo</button>
            <SaveRates shown={canManage} saved={ratesSaved} />
          </div>
        </fieldset>
      </form>
      {error && <p role="alert">Não foi possível calcular o custo. Confira os valores e tente novamente.</p>}
      {quote && <QuoteMemory quote={quote} />}
    </>
  );
}
