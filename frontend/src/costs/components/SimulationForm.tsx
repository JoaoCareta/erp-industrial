import React, { useRef, useState } from "react";
import { minorUnits } from "../../shared/format/money";
import { useRead } from "../../shared/reads/useRead";
import { useApi } from "../../shared/session/PlantSession";
import { ReadError } from "../../shared/ui/ReadError";
import { costPaths, simulate, type CostedProduct, type Quote } from "../api";
import { currency, type CostInputs } from "../domain/pricing";

/** O custo calculado e os parâmetros que o geraram, reaproveitados na sugestão de preço por margem. */
export type Costing = { quote: Quote; inputs: CostInputs };

function useStages(product: CostedProduct) {
  return useRead<string[]>(useApi(), costPaths.stages(product.productId, String(product.version)));
}

const routeError = "Não foi possível carregar o roteiro.";

export function ProductRoute({ product }: { product: CostedProduct }) {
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

function QuoteMemory({ quote }: { quote: Quote }) {
  return (
    <section>
      <h2>Custo direto por kit</h2>
      <strong className="price-result">
        {quote.direct === null ? "Pendente" : currency(minorUnits(quote.direct))}
      </strong>
      <ul>
        {quote.materials.map((m, i) => (
          <li key={i}>
            {m.name} · {m.quantity} {m.unit} × {m.unitCost ?? "sem compra"} = {m.amount ?? "pendente"}
          </li>
        ))}
        {quote.stages.map((s) => (
          <li key={s.name}>
            {s.name} · {s.minutes} min × R$ {s.rate}/h ÷ 60 = R$ {s.amount}
          </li>
        ))}
      </ul>
      <p>
        Materiais: {quote.materialTotal ?? "pendente"} · Mão de obra: {quote.labor} · Serviço externo: {quote.external}
      </p>
      <p>Os totais somam os valores antes do arredondamento para centavos.</p>
    </section>
  );
}

function inputsOf(form: HTMLFormElement, stages: string[]): CostInputs {
  const data = new FormData(form);
  return {
    method: String(data.get("method")),
    external: String(data.get("external")),
    stages: stages.map((name, i) => ({ name, rate: String(data.get("r" + i)) })),
  };
}

type Props = { product: CostedProduct; quote: Quote | null; onCost: (value: Costing | null) => void };

/** Qualquer alteração descarta o custo anterior: o resultado sempre corresponde aos campos visíveis. */
export function CostForm({ product, quote, onCost }: Props) {
  const api = useApi();
  const stages = useStages(product);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(false);
  const revision = useRef(0);
  if (stages.value === "error") return <ReadError retry={stages.reload} message={routeError} />;
  if (!stages.value) return <p>Consultando roteiro…</p>;
  const names = stages.value;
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
          void submit(e.currentTarget);
        }}
      >
        <fieldset disabled={busy}>
          <legend>Custo por kit</legend>
          <label>
            Custo dos materiais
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
                <input name={"r" + i} type="number" min="0" step="0.000001" required />
              </label>
            </fieldset>
          ))}
          <div className="row pricing-fields">
            <label>
              Serviço externo por kit (R$)
              <input name="external" type="number" min="0" step="0.000001" defaultValue="0" required />
            </label>
            <button type="submit">Calcular custo</button>
          </div>
        </fieldset>
      </form>
      {error && <p role="alert">Não foi possível calcular o custo. Confira os valores e tente novamente.</p>}
      {quote && <QuoteMemory quote={quote} />}
    </>
  );
}
