import React from "react";
import { minorUnits } from "../../shared/format/money";
import { currency, percent, rateKeys, rateLabels, type Channel, type outcome } from "../domain/pricing";
import type { EditorSlots } from "./ChannelEditor";

type Result = ReturnType<typeof outcome>;
type Props = {
  channel: Channel;
  productName: string;
  price: number | null;
  direct: string | null;
  result: Result;
  complete: boolean;
  slots: EditorSlots;
};

function resultNote({ margin, net }: Result) {
  if (margin !== null) return percent(margin) + " de margem sobre a venda";
  return net !== null
    ? "Margem indisponível com preço zero."
    : "Informe o preço, o custo e as taxas para estimar o resultado.";
}

function feeText(value: number, shown: string | null, amount: number | null) {
  if (shown === null) return currency(value);
  return amount === null ? shown : shown + " · " + currency(amount);
}

function FeeBreakdown({ channel, productName, result, slots }: Readonly<Omit<Props, "price" | "direct" | "complete">>) {
  return (
    <details>
      <summary>Composição das taxas</summary>
      {rateKeys.map((key, i) => {
        const value = channel.rates[key];
        const amount = result.amounts[i];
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
  const { price, direct, result, complete, slots } = props;
  return (
    <section aria-label="Resumo por unidade">
      <h3>Resultado estimado por unidade</h3>
      <div aria-live="polite">
        <strong className="price-result">{result.net === null ? "—" : currency(result.net)}</strong>
        <p>{resultNote(result)}</p>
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
          {result.fees !== null && <strong>{currency(result.fees)}</strong>}{" "}
          {slots.action("rates", "Taxas e imposto", !complete)}
        </span>
      </div>
      {slots.after("rates")}
      <FeeBreakdown {...props} />
    </section>
  );
}
