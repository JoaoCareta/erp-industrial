import React, { type ReactNode } from "react";
import { Tabs, type Tab } from "@erp/shared/ui/Tabs";

export type OrderTab = "order" | "consumption";
const tabs: Tab<OrderTab>[] = [
  { id: "order", label: "Ordem" },
  { id: "consumption", label: "Consumo" },
];
const PANEL = "order-panel";

/** As abas e o painel delas; a visão do setor e o rascunho, sem Consumo, têm só a Ordem. */
export function OrderPanel({
  tracked,
  tab,
  choose,
  consumption,
  children,
}: Readonly<{
  tracked: boolean;
  tab: OrderTab;
  choose: (tab: OrderTab) => void;
  consumption: ReactNode;
  children: ReactNode;
}>) {
  if (!tracked) return children;
  return (
    <>
      <Tabs label="Partes da OS" tabs={tabs} current={tab} choose={choose} panel={PANEL} />
      <div role="tabpanel" id={PANEL} aria-labelledby={PANEL + "-tab-" + tab}>
        <div hidden={tab !== "consumption"}>{consumption}</div>
        {children}
      </div>
    </>
  );
}
