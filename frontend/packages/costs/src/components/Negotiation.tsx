import React, { useEffect, useState } from "react";
import { centsDecimal, currency, moneyDraft, moneyText, percent, percentageOf } from "@erp/shared/format/money";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { useApi } from "@erp/shared/session/PlantSession";
import { saleOutcome, simulate, type SaleOutcome } from "../api";
import { asUnits, negotiate, switchMode, type Channel, type Offer, type Target } from "../domain/pricing";
import { useEditorSlots, type EditorSlots } from "./ChannelEditor";
import type { PricingProps } from "./ChannelPricing";
import { PriceSummary } from "./PriceSummary";

type Props = PricingProps & { channel: Channel; offer: Offer; changeOffer: (offer: Offer) => void };
type Deal = ReturnType<typeof negotiate>;
type FieldsProps = {
  offer: Offer;
  deal: Deal;
  reference: number | null;
  canTarget: boolean;
  calculating: boolean;
  change: (offer: Offer) => void;
  calculate: () => void;
};

const PENDING: SaleOutcome = {
  fees: { commission: null, fixed: null, payment: null, tax: null },
  total: null,
  net: null,
  margin: null,
};

/** Taxas, líquido e margem que o back calcula para o preço e o custo atuais; até a resposta chegar, nada aparece. */
function useSaleOutcome(productId: string, channel: Channel, price: number | null, direct: string | null) {
  const api = useApi();
  const key = JSON.stringify([productId, channel.id, channel.rates, channel.fixedOverride, price, direct]);
  const [result, setResult] = useState<{ key: string; outcome: SaleOutcome }>();
  useEffect(() => {
    if (price === null) return;
    let current = true;
    const keep = (outcome: SaleOutcome) => {
      if (current) setResult({ key, outcome });
    };
    saleOutcome(api, productId, channel.id, { price, direct }).then(keep, () => keep(PENDING));
    return () => {
      current = false;
    };
  }, [api, key, productId, channel.id, price, direct]);
  return result?.key === key ? result.outcome : PENDING;
}

const inputLabels = { price: "Preço final (R$)", discount: "Desconto (%)", margin: "Margem desejada (%)" };

function OfferFields({ offer, deal, reference, canTarget, calculating, change, calculate }: Readonly<FieldsProps>) {
  const { mode } = offer;
  return (
    <div className="price-fields">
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
      <label>
        {inputLabels[mode]}
        <AmountInput value={moneyText(deal.input)} onValue={(text) => change({ mode, input: moneyDraft(text) })} />
      </label>
      {mode === "margin" && (
        <button type="button" disabled={calculating || !canTarget} onClick={calculate}>
          Calcular preço
        </button>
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

function Hints({ deal, offer, costed, error }: Readonly<{ deal: Deal; offer: Offer; costed: boolean; error: string }>) {
  return (
    <>
      {deal.input && deal.driver === null && <p role="alert">Informe um valor válido com até duas casas decimais.</p>}
      {offer.mode === "margin" && (!costed || !deal.complete) && (
        <p>Calcule o custo do produto e preencha as taxas do canal para sugerir um preço.</p>
      )}
      {error && <p role="alert">{error}</p>}
    </>
  );
}

/** Preço final, desconto sobre a referência ou margem desejada; o resultado por unidade acompanha cada ajuste. */
export function Negotiation(props: Readonly<Props>) {
  const { channel, offer, changeOffer, costing, product, onPrepareSale } = props;
  const api = useApi();
  const slots = useEditorSlots(props);
  const [target, setTarget] = useState<Target | null>(null);
  const [calculating, setCalculating] = useState(false);
  const [error, setError] = useState("");
  const reference = channel.ref;
  const direct = costing ? costing.quote.direct : null;
  const deal = negotiate(channel, offer, costing && { inputs: costing.inputs }, target);
  const outcome = useSaleOutcome(product.productId, channel, deal.price, direct);
  async function calculateTarget(inputs: object, terms: object) {
    const key = deal.key;
    setError("");
    setCalculating(true);
    setTarget(null);
    try {
      const quote = await simulate(api, product.productId, String(product.version), { ...inputs, ...terms });
      setTarget({ key, price: quote.price === null ? null : asUnits(quote.price) });
    } catch {
      setError("Confira a margem desejada. A soma dos percentuais precisa ficar abaixo de 100%.");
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
          reference={reference}
          canTarget={costing !== null && terms !== null}
          calculating={calculating}
          change={(next) => {
            changeOffer(next);
            setError("");
          }}
          calculate={() => costing && terms && void calculateTarget(costing.inputs, terms)}
        />
        <Hints deal={deal} offer={offer} costed={costing !== null} error={error} />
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
      />
    </div>
  );
}
