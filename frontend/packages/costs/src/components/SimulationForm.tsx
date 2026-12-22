import React from "react";
import { moneyText } from "@erp/shared/format/money";
import { stageName } from "@erp/shared/navigation/routes";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { DataTable } from "@erp/shared/ui/DataTable";
import { ReadError } from "@erp/shared/ui/ReadError";
import { costPaths, type CostedProduct, type Quote } from "../api";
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
        {stages.value.map((stage) => (
          <li key={stage}>{stageName(stage)}</li>
        ))}
      </ol>
    </section>
  );
}

type Rates = Record<string, string>;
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
 * uma falha ao lê-las só deixa os campos vazios: a conta segue com o que a pessoa digitar.
 */
export function CostForm(props: Readonly<Props>) {
  const { product, ratesRevision } = props;
  const stages = useStages(product);
  const keepsRates = product.visibleFields?.costs !== false;
  const saved = useRead<Rates>(useApi(), keepsRates ? costPaths.stageRates : null, ratesRevision);
  if (stages.value === "error") return <ReadError retry={stages.reload} message={routeError} />;
  if (!stages.value || (keepsRates && saved.value === null)) return <p>Consultando roteiro…</p>;
  const rates = saved.value === null || saved.value === "error" ? NO_RATES : saved.value;
  return <Simulation {...props} names={stages.value} rates={rates} />;
}

/** Os valores à esquerda e o custo ao lado, sempre à vista; a memória da conta embaixo. */
function Simulation(props: Readonly<Props & { names: string[]; rates: Rates }>) {
  const { quote, names, rates, openRates } = props;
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
          {names.length > 0 && (
            <DataTable
              label="R$/hora desta conta"
              columns={["Etapa", "R$/hora"]}
              rows={names.map((name, i) => ({
                id: name,
                cells: [
                  stageName(name),
                  <RateInput
                    key={rates[name] ?? ""}
                    index={i}
                    stage={stageName(name)}
                    rate={rates[name]}
                    error={refusals["r" + i]}
                  />,
                ],
              }))}
            />
          )}
          {openRates && names.length > 0 && (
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

type RateProps = { index: number; stage: string; rate?: string; error?: string };

function RateInput({ index, stage, rate, error }: Readonly<RateProps>) {
  const errorId = "rate-error-" + index;
  return (
    <div className="cost-rate">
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
