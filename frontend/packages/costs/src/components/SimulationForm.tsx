import React, { useLayoutEffect, useRef, useState } from "react";
import { moneyText } from "@erp/shared/format/money";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { DataTable } from "@erp/shared/ui/DataTable";
import { ReadError } from "@erp/shared/ui/ReadError";
import { itemAt } from "@erp/shared/domain/itemAt";
import { costPaths, type CostedProduct, type Quote } from "../api";
import { stageFields, type Rates, type StageField } from "../domain/stages";
import { CostField } from "./CostField";
import { QuoteLines, QuoteSummary } from "./QuoteMemory";
import { useSimulation, type Costing } from "./useSimulation";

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
        {stageFields(stages.value, {}).map(({ label }) => (
          <li key={label}>{label}</li>
        ))}
      </ol>
    </section>
  );
}

/** Um valor só: outro objeto a cada desenho refaria a conta sem parar. */
const NO_RATES: Rates = {};
type Props = {
  product: CostedProduct;
  quote: Quote | null;
  onCost: (value: Costing | null) => void;
  /** Muda a cada R$/hora salvo na fábrica: as taxas são lidas de novo. */
  ratesRevision: number;
  /** Leva ao R$/hora da fábrica; ausente para quem não o configura. */
  openRates?: () => void;
};

/**
 * O custo do produto a partir das etapas dele e do R$/hora da fábrica. Sem custos visíveis o servidor não devolve taxas, e
 * a falha ao lê-las aparece com nova tentativa: a conta segue com o que a pessoa digitar, que a releitura mantém.
 */
export function CostForm(props: Readonly<Props>) {
  const { product, ratesRevision } = props;
  const stages = useStages(product);
  const keepsRates = product.visibleFields?.costs !== false;
  // A releitura pedida no aviso mantém o digitado; a do R$/hora salvo (outra `ratesRevision`) mostra o valor novo.
  const [retried, setRetried] = useState<number>();
  const retry = () => {
    setRetried(ratesRevision);
    saved.refresh();
  };
  const saved = useRead<Rates>(useApi(), keepsRates ? costPaths.stageRates : null, ratesRevision);
  if (stages.value === "error") return <ReadError retry={stages.reload} message={routeError} />;
  if (!stages.value || (keepsRates && saved.value === null)) return <p>Consultando roteiro…</p>;
  const rates = saved.value === null || saved.value === "error" ? NO_RATES : saved.value;
  return (
    <>
      {/* `refresh`, e não `reload`: o formulário continua montado, com o que já foi digitado. */}
      {saved.value === "error" && (
        <ReadError retry={retry} refusal={saved.refusal} message="Não foi possível carregar o R$/hora da fábrica." />
      )}
      <Simulation
        {...props}
        stages={stageFields(stages.value, rates)}
        rates={rates}
        keepTyped={retried === ratesRevision}
      />
    </>
  );
}

/** Os valores à esquerda e o custo ao lado, sempre à vista; a memória da conta embaixo. */
function Simulation(props: Readonly<Props & { stages: StageField[]; rates: Rates; keepTyped: boolean }>) {
  const { quote, stages, openRates, keepTyped } = props;
  const { form, working, refusals, failed, changed, submit } = useSimulation(props);
  const missing = failed ? "" : "Preencha o R$/hora de cada etapa para ver o custo.";
  const note = working ? "Calculando…" : missing;
  return (
    <>
      <div className="cost-columns cost-simulation">
        <form
          ref={form}
          aria-label="Custo por unidade"
          noValidate
          data-calculates
          onChange={changed}
          onSubmit={(e) => {
            e.preventDefault();
            void submit();
          }}
        >
          <label>
            Custo dos materiais{" "}
            <select name="method">
              <option value="average">Média ponderada</option>
              <option value="last">Última compra</option>
            </select>
          </label>
          {stages.length > 0 && (
            <DataTable
              label="R$/hora desta conta"
              columns={["Etapa", "R$/hora"]}
              rows={stages.map(({ names, label, rate }, i) => ({
                id: itemAt(names, 0),
                cells: [
                  label,
                  <RateInput
                    key="rate"
                    index={i}
                    stage={label}
                    rate={rate}
                    keepTyped={keepTyped}
                    error={refusals["r" + i]}
                  />,
                ],
              }))}
            />
          )}
          {openRates && stages.length > 0 && (
            <p className="cost-hint">
              Mudar o R$/hora aqui só refaz esta conta.{" "}
              <button type="button" className="price-link" onClick={openRates}>
                Alterar para a fábrica
              </button>
            </p>
          )}
          <div className="cost-fields">
            <CostField
              label="Serviço externo por unidade (R$)"
              name="external"
              defaultValue="0,00"
              error={refusals.external}
            />
            <div>
              <button type="submit">Calcular custo</button>
            </div>
          </div>
          {failed && <p role="alert">Não foi possível calcular o custo. Confira os valores e tente novamente.</p>}
        </form>
        <QuoteSummary quote={quote} note={note} />
      </div>
      {quote && <QuoteLines quote={quote} />}
    </>
  );
}

type RateProps = { index: number; stage: string; rate?: string; keepTyped: boolean; error?: string };

function RateInput({ index, stage, rate, keepTyped, error }: Readonly<RateProps>) {
  const errorId = "rate-error-" + index;
  const box = useRef<HTMLDivElement>(null);
  const shown = useRef(rate);
  // Outra taxa da fábrica troca o valor do campo; a leitura sem taxa (falha) não mexe nele, e a primeira que chega pela
  // nova tentativa ([keepTyped]) não passa por cima do que já foi digitado.
  useLayoutEffect(() => {
    const input = box.current?.querySelector("input");
    if (!input || rate === undefined || shown.current === rate) return;
    if (shown.current !== undefined || !keepTyped || !input.value) input.value = moneyText(rate);
    shown.current = rate;
  }, [rate, keepTyped]);
  return (
    <div className="cost-rate" ref={box}>
      <AmountInput
        name={"r" + index}
        aria-label={"R$/hora em " + stage}
        aria-invalid={error !== undefined}
        aria-describedby={error ? errorId : undefined}
        defaultValue={rate ? moneyText(rate) : ""}
      />
      {error && (
        <p id={errorId} className="field-error" role="alert">
          {error}
        </p>
      )}
    </div>
  );
}
