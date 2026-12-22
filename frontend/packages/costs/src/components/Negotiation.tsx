import React, { useState } from "react";
import { centsDecimal, currency, moneyDraft, moneyText, percent, percentageOf } from "@erp/shared/format/money";
import { useApi } from "@erp/shared/session/PlantSession";
import { simulate } from "../api";
import { asUnits, limitRefusal, negotiate, switchMode, type Channel, type Offer, type Target } from "../domain/pricing";
import { useEditorSlots, type EditorSlots } from "./ChannelEditor";
import type { PricingProps } from "./ChannelPricing";
import { CostField } from "./CostField";
import { PriceSummary } from "./PriceSummary";
import { useSaleOutcome } from "./useSaleOutcome";

type Props = PricingProps & { channel: Channel; offer: Offer; changeOffer: (offer: Offer) => void };
type Deal = ReturnType<typeof negotiate>;
type FieldsProps = {
  offer: Offer;
  deal: Deal;
  error?: string;
  reference: number | null;
  canTarget: boolean;
  calculating: boolean;
  change: (offer: Offer) => void;
  calculate: () => void;
};

const inputLabels = { price: "Preço final (R$)", discount: "Desconto (%)", margin: "Margem desejada (%)" };

function OfferFields({
  offer,
  deal,
  error,
  reference,
  canTarget,
  calculating,
  change,
  calculate,
}: Readonly<FieldsProps>) {
  const { mode } = offer;
  return (
    <div className="cost-fields">
      <div>
        <label>
          Ajustar por{" "}
          <select
            value={mode}
            onChange={(e) => change(switchMode(e.target.value as Offer["mode"], reference, deal.price))}
          >
            <option value="price">Preço final</option>
            <option value="discount" disabled={reference === null}>
              Desconto em %
            </option>
            <option value="margin">Margem desejada</option>
          </select>
        </label>
      </div>
      <CostField
        label={inputLabels[mode]}
        value={moneyText(deal.input)}
        error={error}
        onValue={(text) => change({ mode, input: moneyDraft(text) })}
      />
      {mode === "margin" && (
        <div>
          <button type="button" disabled={calculating || !canTarget} onClick={calculate}>
            Calcular preço
          </button>
        </div>
      )}
    </div>
  );
}

function ReferenceRow({ reference, slots }: Readonly<{ reference: number | null; slots: EditorSlots }>) {
  return (
    <>
      <div className="price-row">
        <span>Preço de referência do canal</span>
        <span>
          {reference !== null && <strong>{currency(reference)}</strong>}{" "}
          {slots.action("ref", "Preço de referência", reference === null)}
        </span>
      </div>
      {slots.after("ref")}
    </>
  );
}

function Difference({ difference, reference }: Readonly<{ difference: number | null; reference: number | null }>) {
  const amount = difference === null || reference === null ? null : Math.abs(difference);
  return (
    <div className="price-row">
      <span>{difference !== null && difference < 0 ? "Acréscimo desta venda" : "Desconto desta venda"}</span>
      <strong>
        {amount === null || reference === null
          ? "—"
          : currency(amount) + " · " + percent(percentageOf(amount, reference))}
      </strong>
    </div>
  );
}

/** O valor digitado passa do teto (100% ou o preço máximo), ou o servidor recusou a margem ([refused]). */
function offerError(deal: Deal, offer: Offer, refused: boolean) {
  if (deal.input && deal.driver === null) return limitRefusal(offer.mode !== "price");
  return refused ? "Confira a margem desejada. A soma dos percentuais precisa ficar abaixo de 100%." : undefined;
}

/** Preço final, desconto sobre a referência ou margem desejada; o resultado por unidade acompanha cada ajuste. */
export function Negotiation(props: Readonly<Props>) {
  const { channel, offer, changeOffer, costing, product, onPrepareSale } = props;
  const api = useApi();
  const slots = useEditorSlots(props);
  const [target, setTarget] = useState<Target | null>(null);
  const [calculating, setCalculating] = useState(false);
  // A recusa guarda a chave do pedido, como o preço sugerido: a resposta atrasada de outra margem não aparece.
  const [failed, setFailed] = useState<string | null>(null);
  const reference = channel.ref;
  const direct = costing ? costing.quote.direct : null;
  const deal = negotiate(channel, offer, costing && { inputs: costing.inputs }, target);
  const outcome = useSaleOutcome(product.productId, channel, deal.price, direct);
  async function calculateTarget(inputs: object, terms: object) {
    const key = deal.key;
    setFailed(null);
    setCalculating(true);
    setTarget(null);
    try {
      const quote = await simulate(api, product.productId, String(product.version), { ...inputs, ...terms });
      setTarget({ key, price: quote.price === null ? null : asUnits(quote.price) });
    } catch {
      setFailed(key);
    } finally {
      setCalculating(false);
    }
  }
  const { price, terms } = deal;
  return (
    <div className="cost-columns">
      <section>
        <h3>Condições da venda</h3>
        <ReferenceRow reference={reference} slots={slots} />
        <OfferFields
          offer={offer}
          deal={deal}
          error={offerError(deal, offer, failed === deal.key)}
          reference={reference}
          canTarget={costing !== null && terms !== null}
          calculating={calculating}
          change={(next) => {
            changeOffer(next);
            setFailed(null);
          }}
          calculate={() => costing && terms && void calculateTarget(costing.inputs, terms)}
        />
        {offer.mode === "margin" && !(costing && deal.complete) && (
          <p>Calcule o custo do produto e preencha as taxas do canal para sugerir um preço.</p>
        )}
        <Difference difference={deal.difference} reference={reference} />
        {onPrepareSale && (
          <button
            className="price-use"
            type="button"
            disabled={price === null}
            onClick={() =>
              price !== null &&
              onPrepareSale({
                productId: product.productId,
                channelId: channel.id,
                channel: channel.name,
                unitPrice: centsDecimal(price),
                referencePrice: reference === null ? null : centsDecimal(reference),
              })
            }
          >
            Usar nesta venda
          </button>
        )}
      </section>
      <PriceSummary
        channel={channel}
        productName={product.name}
        price={price}
        direct={direct}
        result={outcome}
        complete={deal.complete}
        slots={slots}
        openCost={props.openCost}
      />
    </div>
  );
}
