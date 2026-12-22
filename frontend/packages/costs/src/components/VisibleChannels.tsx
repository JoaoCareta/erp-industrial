import React from "react";
import { currency, percent } from "@erp/shared/format/money";
import { rateKeys, rateLabels, type Channel } from "../domain/pricing";

function Rates({ channel }: Readonly<{ channel: Channel }>) {
  return (
    <>
      {rateKeys.map((key) => {
        const amount = channel.rates[key];
        return (
          amount != null && (
            <div className="price-row" key={key}>
              <dt>{rateLabels[key]}</dt>
              <dd>{key === "fixed" ? currency(amount) : percent(amount)}</dd>
            </div>
          )
        );
      })}
      {channel.fixedOverride != null && (
        <div className="price-row">
          <dt>Taxa fixa do produto</dt>
          <dd>{currency(channel.fixedOverride)}</dd>
        </div>
      )}
    </>
  );
}

/** Canal parcialmente visível: só os valores liberados, sem resultado ou margem derivados de campos ocultos. */
export function VisibleChannels({ channels }: Readonly<{ channels: Channel[] }>) {
  const active = channels.filter((c) => c.active);
  return (
    <section>
      <h3>Canais de venda</h3>
      {active.map((channel) => (
        <article key={channel.id}>
          <h4>{channel.name}</h4>
          <dl>
            {channel.visibleFields?.prices && channel.ref != null && (
              <div className="price-row">
                <dt>Preço de referência</dt>
                <dd>{currency(channel.ref)}</dd>
              </div>
            )}
            {channel.visibleFields?.margin && <Rates channel={channel} />}
          </dl>
        </article>
      ))}
      {active.length === 0 && <p>Nenhum canal ativo.</p>}
    </section>
  );
}
