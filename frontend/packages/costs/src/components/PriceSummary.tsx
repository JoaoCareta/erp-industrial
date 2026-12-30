import React from "react";
import { currency, minorUnits, percent } from "@erp/shared/format/money";
import { ReadError } from "@erp/shared/ui/ReadError";
import type { SaleOutcome } from "../api";
import { rateKeys, rateLabels, type Channel } from "../domain/pricing";
import type { EditorSlots } from "./ChannelEditor";
import type { OutcomeFailure } from "./useSaleOutcome";

type Result = SaleOutcome;
type Props = {
  channel: Channel;
  productName: string;
  price: number | null;
  direct: string | null;
  result: Result;
  /** O servidor não calculou este resultado. */
  failure?: OutcomeFailure;
  complete: boolean;
  slots: EditorSlots;
  /** Abre a aba "Custo do produto"; ausente para quem não calcula o custo. */
  openCost?: () => void;
};

/** O líquido negativo: a venda dá prejuízo, com o destaque de alerta. */
const isLoss = ({ net }: Result) => net !== null && net < 0;

function resultNote(result: Result) {
  const { margin, net } = result;
  if (margin !== null)
    return (isLoss(result) ? "Venda com prejuízo: " : "") + percent(margin) + " de margem sobre a venda";
  return net !== null ? "Margem indisponível com preço zero." : "Informe o preço e as taxas para estimar o resultado.";
}

/** Sem o custo calculado não há resultado: a nota leva à aba em que ele se calcula (o custo é só simulação, não fica salvo). */
function ResultNote({ result, direct, openCost }: Readonly<Pick<Props, "result" | "direct" | "openCost">>) {
  if (direct === null && openCost)
    return (
      <p>
        Calcule o custo na aba{" "}
        <button type="button" className="price-link" aria-label="Abrir a aba Custo do produto" onClick={openCost}>
          Custo do produto
        </button>{" "}
        para estimar o resultado.
      </p>
    );
  return <p>{resultNote(result)}</p>;
}

function feeText(value: number, shown: string | null, amount: number | null) {
  if (shown === null) return currency(value);
  return amount === null ? shown : shown + " · " + currency(amount);
}

function FeeBreakdown({ channel, productName, result, slots }: Readonly<Omit<Props, "price" | "direct" | "complete">>) {
  return (
    <details>
      <summary>Composição das taxas</summary>
      {rateKeys.map((key) => {
        const value = channel.rates[key];
        const amount = result.fees[key];
        const shown = key === "fixed" || value === null ? null : percent(value);
        return (
          <React.Fragment key={key}>
            <div className="price-row">
              <span>
                {rateLabels[key]}
                <small>{key === "fixed" ? "Padrão em R$ por unidade" : "Percentual sobre o preço final"}</small>
              </span>
              <span>
                {value !== null && <strong>{feeText(value, shown, amount)}</strong>}{" "}
                {slots.action(key, rateLabels[key], value === null)}
              </span>
            </div>
            {slots.after(key)}
          </React.Fragment>
        );
      })}
      <div className="price-row">
        <span>Taxa fixa específica de {productName}</span>
        <span>
          {channel.fixedOverride === null ? "Padrão do canal" : currency(channel.fixedOverride)}{" "}
          {slots.action("fixedOverride", "Taxa fixa específica")}
        </span>
      </div>
      {slots.after("fixedOverride")}
    </details>
  );
}

/** Resultado estimado por unidade: preço final menos custo direto e taxas do canal. */
export function PriceSummary(props: Readonly<Props>) {
  const { price, direct, result, failure, complete, slots, openCost } = props;
  return (
    <section aria-label="Resumo por unidade">
      <h3>Resultado estimado por unidade</h3>
      <div aria-live="polite">
        <strong className={isLoss(result) ? "price-result price-loss" : "price-result"}>
          {result.net === null ? "—" : currency(result.net)}
        </strong>
        {failure ? (
          <ReadError {...failure} message="Não foi possível calcular as taxas desta venda." />
        ) : (
          <ResultNote result={result} direct={direct} openCost={openCost} />
        )}
      </div>
      <div className="price-row">
        <span>Preço final</span>
        <strong>{price === null ? "—" : currency(price)}</strong>
      </div>
      <div className="price-row">
        <span>Custo do produto</span>
        <strong>{direct === null ? "Pendente" : currency(minorUnits(direct))}</strong>
      </div>
      <div className="price-row">
        <span>
          Taxas e imposto estimados <small>Total calculado por unidade</small>
        </span>
        <span>
          {result.total !== null && <strong>{currency(result.total)}</strong>}{" "}
          {slots.action("rates", "Taxas e imposto", !complete)}
        </span>
      </div>
      {slots.after("rates")}
      <FeeBreakdown {...props} />
    </section>
  );
}
