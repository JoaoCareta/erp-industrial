import React, { useState, type ReactNode } from "react";
import { ReadError } from "@erp/shared/ui/ReadError";
import type { CostedProduct } from "../api";
import type { Channel, PreparedSale } from "../domain/pricing";
import { BasePrice } from "./BasePrice";
import { ChannelPricing } from "./ChannelPricing";
import { ChannelSettings } from "./ChannelSettings";
import { CostForm, ProductRoute, type Costing } from "./SimulationForm";
import { useChannels, type Channels } from "./useChannels";
import { VisibleChannels } from "./VisibleChannels";

type Props = {
  product?: CostedProduct;
  canManage: boolean;
  canSimulate: boolean;
  onPrepareSale?: (draft: PreparedSale) => void;
  /** O R$/hora da fábrica salvo no custo do produto. */
  onRatesSaved?: () => void;
  /** Muda a cada R$/hora salvo na fábrica: o custo do produto relê as taxas. */
  ratesRevision?: number;
};
type Tab = "cost" | "price";

/** Com visibilidade parcial não há resultado derivado de campos ocultos: só os valores liberados. */
function ChannelsLoaded({
  channels,
  children,
}: Readonly<{ channels: Channels; children: (list: Channel[]) => ReactNode }>) {
  const { read, list } = channels;
  if (read.value === "error")
    return <ReadError retry={read.reload} message="Não foi possível carregar os canais de venda." />;
  if (!list) return <p>Consultando canais…</p>;
  return channels.partial ? <VisibleChannels channels={list} /> : children(list);
}

function SheetTabs({ tab, canSeeCosts, open }: Readonly<{ tab: Tab; canSeeCosts: boolean; open: (tab: Tab) => void }>) {
  return (
    <fieldset className="cost-tabs" aria-label="Seções da ficha">
      <button type="button" aria-pressed={tab === "cost"} onClick={() => open("cost")}>
        {canSeeCosts ? "Custo do produto" : "Roteiro do produto"}
      </button>
      <button type="button" aria-pressed={tab === "price"} onClick={() => open("price")}>
        Preços por canal
      </button>
    </fieldset>
  );
}

type SheetProps = Props & { product: CostedProduct; channels: Channels; open: () => void };

function Sheet(props: Readonly<SheetProps>) {
  const { product, canManage, canSimulate, onPrepareSale, onRatesSaved, ratesRevision, channels, open } = props;
  const [tab, setTab] = useState<Tab>("cost");
  const [cost, setCost] = useState<Costing | null>(null);
  const canSeeCosts = product.visibleFields?.costs !== false;
  return (
    <>
      <SheetTabs
        tab={tab}
        canSeeCosts={canSeeCosts}
        open={(next) => {
          if (next === "price") open();
          setTab(next);
        }}
      />
      <div hidden={tab !== "cost"}>
        {canSeeCosts && canSimulate ? (
          <CostForm
            product={product}
            quote={cost?.quote ?? null}
            onCost={setCost}
            canManage={canManage}
            onRatesSaved={onRatesSaved}
            ratesRevision={ratesRevision}
          />
        ) : (
          <ProductRoute product={product} />
        )}
        {canManage && product.visibleFields?.prices !== false && <BasePrice product={product} />}
      </div>
      <div hidden={tab !== "price"}>
        <ChannelsLoaded channels={channels}>
          {(list) => (
            <ChannelPricing
              channels={list}
              product={product}
              costing={cost}
              canManage={canManage}
              busy={channels.busy}
              write={channels.write}
              onPrepareSale={onPrepareSale}
              openCost={canSeeCosts && canSimulate ? () => setTab("cost") : undefined}
            />
          )}
        </ChannelsLoaded>
      </div>
    </>
  );
}

/** Custo por unidade, preços por canal e, para quem gerencia, a configuração dos canais da unidade. */
export function ProductSheet(props: Readonly<Props>) {
  const { product, canManage, canSimulate, onPrepareSale, onRatesSaved, ratesRevision } = props;
  const [settings, setSettings] = useState(false);
  const [requested, setRequested] = useState(false);
  const channels = useChannels(product?.productId, requested);
  return (
    <>
      {canManage && (
        <button
          className="configure-channels"
          type="button"
          aria-expanded={settings}
          disabled={channels.busy}
          onClick={() => {
            setRequested(true);
            setSettings(!settings);
          }}
        >
          {settings ? "Voltar à ficha" : "Configurar canais"}
        </button>
      )}
      <div hidden={settings}>
        {product && (
          <Sheet
            product={product}
            canManage={canManage}
            canSimulate={canSimulate}
            onPrepareSale={onPrepareSale}
            onRatesSaved={onRatesSaved}
            ratesRevision={ratesRevision}
            channels={channels}
            open={() => setRequested(true)}
          />
        )}
      </div>
      {settings && (
        <div className="cost-config">
          <ChannelsLoaded channels={channels}>
            {(list) => <ChannelSettings channels={list} write={channels.write} busy={channels.busy} />}
          </ChannelsLoaded>
        </div>
      )}
    </>
  );
}
