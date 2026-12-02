import React, { useRef, useState } from "react";
import { ApiError } from "../../shared/api/http";
import { useRead } from "../../shared/reads/useRead";
import { useApi } from "../../shared/session/PlantSession";
import { ReadError } from "../../shared/ui/ReadError";
import { costPaths, simulate, type Quote } from "../api";

const numeric = (name: string, label: string) => (
  <label>
    {label}
    <input name={name} type="number" required min="0" step="0.000001" />
  </label>
);

function QuoteMemory({ quote }: { quote: Quote }) {
  return (
    <section>
      <h2>Memória de cálculo · {quote.channel}</h2>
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
      <p>Os totais somam os valores antes do arredondamento para centavos.</p>
      <p>
        Materiais: {quote.materialTotal ?? "pendente"} · Mão de obra: {quote.labor} · Serviço externo: {quote.external}
      </p>
      <p>
        Custo direto: {quote.direct ?? "pendente"} · Preço sugerido: {quote.price ?? "pendente"}
      </p>
    </section>
  );
}

function body(form: HTMLFormElement, steps: string[]) {
  const data = new FormData(form);
  const v = (k: string) => String(data.get(k));
  return {
    method: v("method"),
    channel: v("channel"),
    commission: v("commission"),
    tax: v("tax"),
    margin: v("margin"),
    external: v("external"),
    stages: steps.map((name, i) => ({ name, rate: v("r" + i) })),
  };
}

/** Qualquer alteração descarta o resultado anterior: a memória sempre corresponde aos campos visíveis. */
export function SimulationForm({ productId, version }: { productId: string; version: string }) {
  const api = useApi();
  const stages = useRead<string[]>(api, costPaths.stages(productId, version));
  const [quote, setQuote] = useState<Quote | null>(null);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const revision = useRef(0);
  if (stages.value === "error")
    return <ReadError retry={stages.reload} message="Não foi possível carregar os dados da produção." />;
  if (!stages.value) return <p>Consultando roteiro…</p>;
  const steps = stages.value;
  async function submit(form: HTMLFormElement) {
    setBusy(true);
    setError("");
    setQuote(null);
    const current = revision.current;
    try {
      const result = await simulate(api, productId, version, body(form, steps));
      if (current === revision.current) setQuote(result);
    } catch (reason) {
      setError((reason instanceof ApiError && reason.serverMessage) || "Confira os parâmetros e as deduções do canal.");
    } finally {
      setBusy(false);
    }
  }
  return (
    <>
      <form
        onChange={() => {
          revision.current++;
          setQuote(null);
          setError("");
        }}
        onSubmit={(e) => {
          e.preventDefault();
          void submit(e.currentTarget);
        }}
      >
        <fieldset disabled={busy}>
          <legend>Simulação por kit</legend>
          <label>
            Custo dos materiais
            <select name="method">
              <option value="average">Média ponderada</option>
              <option value="last">Última compra</option>
            </select>
          </label>
          {steps.map((name, i) => (
            <fieldset key={name}>
              <legend>{name}</legend>
              {numeric("r" + i, "R$/hora em " + name)}
            </fieldset>
          ))}
          <div className="row pricing-fields">
            {numeric("external", "Serviço externo por kit (R$)")}
            <label>
              Canal
              <input required maxLength={120} name="channel" />
            </label>
            {numeric("commission", "Comissão (%)")}
            {numeric("tax", "Imposto (%)")}
            {numeric("margin", "Margem (%)")}
            <button type="submit">Calcular preço</button>
          </div>
        </fieldset>
      </form>
      {error && <p role="alert">{error}</p>}
      {quote && <QuoteMemory quote={quote} />}
    </>
  );
}
