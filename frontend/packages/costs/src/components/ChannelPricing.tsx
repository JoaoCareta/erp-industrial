import React, { useState } from "react";
import type { CostedProduct } from "../api";
import type { Channel, Offer, PreparedSale, WriteChannel } from "../domain/pricing";
import { Negotiation } from "./Negotiation";
import type { Costing } from "./SimulationForm";

export type PricingProps = {
  channels: Channel[];
  product: CostedProduct;
  costing: Costing | null;
  canManage: boolean;
  busy: boolean;
  write: WriteChannel;
  onPrepareSale?: (draft: PreparedSale) => void;
  /** Abre a aba "Custo do produto", onde o custo se calcula; ausente para quem não calcula. */
  openCost?: () => void;
};

/** Negociação por canal habilitado. Cada canal guarda o seu ajuste enquanto a ficha estiver aberta. */
export function ChannelPricing(props: Readonly<PricingProps>) {
  const [id, setId] = useState("");
  const [offers, setOffers] = useState<Record<string, Offer>>({});
  const enabled = props.channels.filter((c) => c.active);
  const channel = enabled.find((c) => c.id === id);
  return (
    <>
      <label>
        Canal de venda{" "}
        <select value={channel?.id ?? ""} onChange={(e) => setId(e.target.value)}>
          <option value="">Selecione o canal</option>
          {enabled.map((c) => (
            <option key={c.id} value={c.id}>
              {c.name}
            </option>
          ))}
        </select>
      </label>
      {enabled.length === 0 && <p>Nenhum canal habilitado para esta unidade.</p>}
      {channel && (
        <Negotiation
          key={channel.id}
          {...props}
          channel={channel}
          offer={offers[channel.id] ?? { mode: "price" }}
          changeOffer={(offer) => setOffers((current) => ({ ...current, [channel.id]: offer }))}
        />
      )}
    </>
  );
}
