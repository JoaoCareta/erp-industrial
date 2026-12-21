import React, { useCallback, useLayoutEffect, useRef, useState } from "react";
import { moneyText, moneyValue } from "@erp/shared/format/money";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { ReadError } from "@erp/shared/ui/ReadError";
import { costPaths, simulate, type CostedProduct, type Quote } from "../api";
import { formText } from "@erp/shared/ui/forms";
import { costInputsRefusal, type CostInputs } from "../domain/pricing";
import { changedRates, RatesLine, refusedStage, saveRates, type RatesOutcome } from "./PlantStageRates";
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

/** A mesma taxa salva: as duas ausentes, ou o mesmo número ("12.5" e "12.50"). */
const sameRate = (a?: string, b?: string) => (a === undefined || b === undefined ? a === b : Number(a) === Number(b));

/**
 * Salvar R$/hora envia o formulário, como o Calcular custo: o que foi salvo não fica como informação não salva da tela. Só
 * para quem configura Custos e vê os custos.
 */
function SaveRates({ shown, outcome }: Readonly<{ shown: boolean; outcome: RatesOutcome }>) {
  if (!shown) return null;
  return (
    <>
      <button type="submit" value={SAVE_RATES}>
        Salvar R$/hora
      </button>
      <RatesLine outcome={outcome} />
    </>
  );
}

type Rates = Record<string, string>;

type SavedRates = {
  product: CostedProduct;
  /** Muda a cada R$/hora salvo na fábrica: as taxas são lidas de novo. */
  revision?: number;
  /** As etapas do produto, quando já lidas. */
  route: string[] | null;
  /** Uma leitura nova mudou alguma etapa do produto: o custo calculado com a taxa anterior sai. */
  changed: () => void;
  /** O formulário salvou: a lista de etapas da fábrica relê. */
  saved?: () => void;
};

/**
 * O R$/hora da fábrica para o custo do produto. Sem custos visíveis o servidor não devolve nem aceita taxas: a simulação segue
 * sem gravar, e uma falha ao ler só deixa os campos vazios. [save] grava só as etapas que mudaram, sem desfazer o que foi
 * salvo na lista da fábrica.
 */
function useSavedRates({ product, revision, route, changed, saved }: SavedRates) {
  const api = useApi();
  const keepsRates = product.visibleFields?.costs !== false;
  const read = useRead<Rates>(api, keepsRates ? costPaths.stageRates : null, revision);
  const [outcome, setOutcome] = useState<RatesOutcome>(null);
  const filled = useRef<Rates | null>(null);
  const current = read.value && read.value !== "error" ? read.value : null;
  // Antes da pintura: a tela nunca mostra, nem por um quadro, o custo calculado com a taxa anterior ao lado da nova.
  useLayoutEffect(() => {
    if (!current || !route) return;
    const before = filled.current;
    filled.current = current;
    if (before && route.some((name) => !sameRate(before[name], current[name]))) changed();
  }, [current, route, changed]);
  const rates = current ?? {};
  async function save(form: HTMLFormElement, names: string[]) {
    const sent = changedRates(form, names, rates);
    setOutcome(null);
    const outcome = await saveRates(api, sent, "R$/hora salvo para a fábrica.");
    setOutcome(outcome);
    if (outcome?.ok && Object.keys(sent).length) {
      // O salvo vale na hora, sem descartar o custo: os campos já mostram estas taxas.
      filled.current = { ...rates, ...sent };
      read.setValue(filled.current);
      saved?.();
    }
  }
  return { loading: keepsRates && read.value === null, rates, outcome, save, clear: () => setOutcome(null) };
}

type Props = {
  product: CostedProduct;
  quote: Quote | null;
  onCost: (value: Costing | null) => void;
  /** Configura Custos: só assim o R$/hora pode ser salvo na fábrica. */
  canManage: boolean;
  /** Avisa que o R$/hora da fábrica mudou, para a lista de etapas reler. */
  onRatesSaved?: () => void;
  /** Muda a cada R$/hora salvo na fábrica: as taxas são lidas de novo. */
  ratesRevision?: number;
};

/**
 * Qualquer alteração descarta o custo anterior. Calcular nunca grava: o R$/hora é configuração da gestão, salvo por
 * quem configura Custos, e volta preenchido em qualquer produto com a mesma etapa. O R$/hora salvo em outro lugar da tela
 * ([ratesRevision]) volta ao campo da etapa, e o custo calculado com a taxa anterior sai; Salvar R$/hora grava só as etapas
 * que mudaram, sem desfazer o que foi salvo na lista da fábrica.
 */
export function CostForm({ product, quote, onCost, canManage, onRatesSaved, ratesRevision }: Readonly<Props>) {
  const api = useApi();
  const stages = useStages(product);
  const [busy, setBusy] = useState(false);
  /** A recusa do cálculo: o campo acima do teto, marcado e sem envio, ou a falha do servidor, sem campo. */
  const [error, setError] = useState<{ field?: string; text: string } | null>(null);
  const revision = useRef(0);
  const discard = useCallback(() => {
    revision.current++;
    onCost(null);
  }, [onCost]);
  const route = Array.isArray(stages.value) ? stages.value : null;
  const saved = useSavedRates({ product, revision: ratesRevision, route, changed: discard, saved: onRatesSaved });
  if (stages.value === "error") return <ReadError retry={stages.reload} message={routeError} />;
  if (!stages.value || saved.loading) return <p>Consultando roteiro…</p>;
  const names = stages.value;
  const { rates } = saved;
  async function submit(form: HTMLFormElement) {
    const inputs = inputsOf(form, names);
    const current = revision.current;
    const refusal = costInputsRefusal(inputs);
    onCost(null);
    if (refusal) return setError(refusal);
    setBusy(true);
    setError(null);
    try {
      const value = await simulate(api, product.productId, String(product.version), inputs);
      if (current === revision.current) onCost({ inputs, quote: value });
    } catch {
      setError({ text: "Não foi possível calcular o custo. Confira os valores e tente novamente." });
    } finally {
      setBusy(false);
    }
  }
  return (
    <>
      <form
        onChange={() => {
          revision.current++;
          onCost(null);
          setError(null);
          saved.clear();
        }}
        onSubmit={(e) => {
          e.preventDefault();
          const by = (e.nativeEvent as SubmitEvent).submitter;
          if (by instanceof HTMLButtonElement && by.value === SAVE_RATES) void saved.save(e.currentTarget, names);
          else void submit(e.currentTarget);
        }}
      >
        <fieldset disabled={busy}>
          <legend>Custo por unidade</legend>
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
                <AmountInput
                  key={rates[name]}
                  name={"r" + i}
                  required
                  aria-invalid={refusedStage(saved.outcome, name) || error?.field === "r" + i}
                  defaultValue={rates[name] ? moneyText(rates[name]) : ""}
                />
              </label>
            </fieldset>
          ))}
          <div className="row pricing-fields">
            <label>
              Serviço externo por unidade (R$)
              <AmountInput name="external" defaultValue="0" required aria-invalid={error?.field === "external"} />
            </label>
            <button type="submit">Calcular custo</button>
            <SaveRates shown={canManage} outcome={saved.outcome} />
          </div>
        </fieldset>
      </form>
      {error && <p role="alert">{error.text}</p>}
      {quote && <QuoteMemory quote={quote} />}
    </>
  );
}
