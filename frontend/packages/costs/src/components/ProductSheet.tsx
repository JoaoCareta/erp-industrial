import React, { useState, type ReactNode } from "react";
import { ReadError } from "@erp/shared/ui/ReadError";
import { Tabs } from "@erp/shared/ui/Tabs";
import { Loading } from "@erp/shared/ui/Loading";
import type { CostedProduct } from "../api";
import type { Channel, PreparedSale } from "../domain/pricing";
import { BasePrice } from "./BasePrice";
import { ChannelPricing } from "./ChannelPricing";
import { ChannelSettings } from "./ChannelSettings";
import { CostForm, ProductRoute } from "./SimulationForm";
import { useChannels, type Channels } from "./useChannels";
import type { Costing } from "./useSimulation";
import { VisibleChannels } from "./VisibleChannels";

type Props = {
  product?: CostedProduct;
  canManage: boolean;
  canSimulate: boolean;
  onPrepareSale?: (draft: PreparedSale) => void;
  /** Leva ao R$/hora da fábrica; ausente para quem não o configura. */
  openRates?: () => void;
  /** Muda a cada R$/hora salvo na fábrica: o custo do produto relê as taxas. */
  ratesRevision: number;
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
  if (!list) return <Loading>Consultando canais…</Loading>;
  return channels.partial ? <VisibleChannels channels={list} /> : children(list);
}

/** O painel guarda as duas seções montadas: trocar de aba não perde o custo nem a negociação. */
const PANEL = "cost-panel";
type SheetProps = Props & { product: CostedProduct; channels: Channels; open: () => void };

function Sheet(props: Readonly<SheetProps>) {
  const { product, canManage, canSimulate, onPrepareSale, openRates, ratesRevision, channels, open } = props;
  const [tab, setTab] = useState<Tab>("cost");
  const [cost, setCost] = useState<Costing | null>(null);
  const canSeeCosts = product.visibleFields?.costs !== false;
  return (
    <>
      <Tabs
        label="Seções da ficha"
        tabs={[
          { id: "cost", label: canSeeCosts ? "Custo do produto" : "Roteiro do produto" },
          { id: "price", label: "Preços por canal" },
        ]}
        current={tab}
        choose={(next) => {
          if (next === "price") open();
          setTab(next);
        }}
        panel={PANEL}
      />
      <div id={PANEL} role="tabpanel" aria-labelledby={PANEL + "-tab-" + tab}>
        <div hidden={tab !== "cost"}>
          {canSeeCosts && canSimulate ? (
            <CostForm
              product={product}
              quote={cost?.quote ?? null}
              onCost={setCost}
              openRates={openRates}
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
      </div>
    </>
  );
}

/** Custo por unidade, preços por canal e, para quem gerencia, a configuração dos canais da unidade. */
export function ProductSheet(props: Readonly<Props>) {
  const { product, canManage, canSimulate, onPrepareSale, openRates, ratesRevision } = props;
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
            openRates={openRates}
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
