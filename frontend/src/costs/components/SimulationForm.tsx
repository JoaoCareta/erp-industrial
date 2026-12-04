import React, { useRef, useState } from "react";
import { minorUnits, money, moneyText, moneyValue } from "../../shared/format/money";
import { useRead } from "../../shared/reads/useRead";
import { useApi } from "../../shared/session/PlantSession";
import { AmountInput } from "../../shared/ui/AmountInput";
import { ReadError } from "../../shared/ui/ReadError";
import {
  costPaths,
  saveMaterialPrices,
  saveStageRates,
  simulate,
  type CostedProduct,
  type Quote,
  type SimulationMaterial,
} from "../api";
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

/** Quantidade e minutos com vírgula e no máximo quatro casas, sem a cauda do cálculo exato. */
const amount = (value: string) => Number(value).toLocaleString("pt-BR", { maximumFractionDigits: 4 });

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
            {m.name} · {amount(m.quantity)} {m.unit} × {m.unitCost === null ? "sem preço" : money(m.unitCost)} ={" "}
            {m.amount === null ? "pendente" : money(m.amount)}
          </li>
        ))}
        {quote.stages.map((s) => (
          <li key={s.name}>
            {s.name} · {amount(s.minutes)} min × {money(s.rate)}/h ÷ 60 = {money(s.amount)}
          </li>
        ))}
      </ul>
      <p>
        Materiais: {quote.materialTotal === null ? "pendente" : money(quote.materialTotal)} · Mão de obra:{" "}
        {money(quote.labor)} · Serviço externo: {money(quote.external)}
      </p>
      <p>Os totais somam os valores antes do arredondamento para centavos.</p>
    </section>
  );
}

function inputsOf(form: HTMLFormElement, stages: string[], materials: SimulationMaterial[]): CostInputs {
  const data = new FormData(form);
  return {
    // O preço de cada material é digitado na tela; a compra só entra para material sem preço.
    method: "last",
    external: moneyValue(String(data.get("external"))),
    stages: stages.map((name, i) => ({ name, rate: moneyValue(String(data.get("r" + i))) })),
    materials: Object.fromEntries(materials.map((m, i) => [m.id, moneyValue(String(data.get("m" + i)))])),
  };
}

function MaterialFields({ materials }: { materials: SimulationMaterial[] }) {
  if (materials.length === 0) return null;
  return (
    <fieldset>
      <legend>Materiais</legend>
      {materials.map((m, i) => (
        <label key={m.id}>
          {m.name}: R$ por {m.unit} ({amount(m.perKit)} {m.unit} por kit)
          <AmountInput name={"m" + i} required defaultValue={m.price ? moneyText(m.price) : ""} />
        </label>
      ))}
    </fieldset>
  );
}

type Props = { product: CostedProduct; quote: Quote | null; onCost: (value: Costing | null) => void };

/**
 * Simulador do custo de produção: R$/hora das etapas, preço de cada material e serviço externo, todos digitados.
 * Qualquer alteração descarta o custo anterior. As taxas e os preços digitados ficam gravados e voltam preenchidos.
 */
/** Etapas, materiais e taxas gravadas; enquanto algo falta, `view` é o aviso de leitura. */
function useCostSetup(product: CostedProduct, keepsRates: boolean) {
  const api = useApi();
  const stages = useStages(product);
  const materials = useRead<SimulationMaterial[]>(api, costPaths.materials(product.productId, String(product.version)));
  const saved = useRead<Record<string, string>>(api, keepsRates ? costPaths.stageRates : null);
  if (stages.value === "error") return { view: <ReadError retry={stages.reload} message={routeError} /> };
  if (materials.value === "error") return { view: <ReadError retry={materials.reload} message={routeError} /> };
  if (!stages.value || !materials.value || (keepsRates && saved.value === null))
    return { view: <p>Consultando roteiro…</p> };
  // Uma falha ao ler as taxas gravadas só deixa os campos vazios, como antes.
  const rates = saved.value && saved.value !== "error" ? saved.value : {};
  return { names: stages.value, items: materials.value, rates };
}

export function CostForm({ product, quote, onCost }: Props) {
  const api = useApi();
  // Sem custos visíveis o servidor não devolve nem aceita taxas e preços: a simulação segue sem gravar.
  const keepsRates = product.visibleFields?.costs !== false;
  const setup = useCostSetup(product, keepsRates);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(false);
  const revision = useRef(0);
  if ("view" in setup) return setup.view;
  const { names, items, rates } = setup;
  async function submit(form: HTMLFormElement) {
    const inputs = inputsOf(form, names, items);
    const current = revision.current;
    setBusy(true);
    setError(false);
    onCost(null);
    try {
      if (keepsRates) await saveStageRates(api, Object.fromEntries(inputs.stages.map((s) => [s.name, s.rate])));
      if (keepsRates && items.length > 0) await saveMaterialPrices(api, inputs.materials);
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
          <MaterialFields materials={items} />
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
          </div>
        </fieldset>
      </form>
      {error && <p role="alert">Não foi possível calcular o custo. Confira os valores e tente novamente.</p>}
      {quote && <QuoteMemory quote={quote} />}
    </>
  );
}
