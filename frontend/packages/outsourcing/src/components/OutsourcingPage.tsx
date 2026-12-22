import React, { useState } from "react";
import { todayIn } from "@erp/shared/format/dates";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useAllowed, useTimeZone } from "@erp/shared/session/PlantSession";
import { LastAction } from "@erp/shared/ui/EntryArea";
import { ReadError } from "@erp/shared/ui/ReadError";
import { Tabs, type Tab } from "@erp/shared/ui/Tabs";
import { outsourcingPaths } from "../api";
import { OPEN_LOTS } from "../domain/lots";
import { openingFilter } from "../domain/statement";
import { LotsPanel } from "./LotsPanel";
import { LotTotals } from "./LotTotals";
import { NewDispatch } from "./NewDispatch";
import { PartnerStatement } from "./PartnerStatement";
import { useLots } from "./useLots";
import "../lots.css";

type View = "lots" | "summary";
const tabs: Tab<View>[] = [
  { id: "lots", label: "Lotes" },
  { id: "summary", label: "Resumo" },
];
const PANEL = "outsourcing-panel";

/** Lotes enviados a terceiros: mandar e receber na primeira aba, o que cada um fez e quanto pagar na segunda. */
export function OutsourcingPage({ lotId }: Readonly<{ lotId?: string }>) {
  const canWrite = useAllowed("outsourcing.write.unit", "outsourcing.write");
  const zone = useTimeZone();
  const [view, setView] = useState<View>("lots");
  const [sending, setSending] = useState(false);
  // Cada registro relê tudo o que está na tela sem sair dela.
  const [revision, setRevision] = useState(0);
  const refresh = () => setRevision((n) => n + 1);
  const partners = useRead<string[]>(useApi(), outsourcingPaths.partners, revision);
  // Os filtros moram na página: trocar de aba ou uma falha não os perde.
  const [statement, setStatement] = useState(() => openingFilter(todayIn(zone)));
  const lots = useLots(lotId, revision);
  const open = (id: string) => {
    setView("lots");
    lots.open(id);
  };
  // Só a confirmação da última ação fica, a do formulário que registrou (Dia na fábrica, A1-43).
  return (
    <LastAction>
      <div className="page-actions lot-top">
        <Tabs label="Terceiros" tabs={tabs} current={view} choose={setView} panel={PANEL} />
        {canWrite && (
          <button
            type="button"
            className="lot-new"
            aria-expanded={sending}
            aria-controls="lot-dispatch"
            onClick={() => setSending(!sending)}
          >
            Nova remessa
          </button>
        )}
      </div>
      {canWrite && (
        // Fechado, o formulário só se esconde: o que já foi digitado continua nele.
        <div id="lot-dispatch" hidden={!sending}>
          <NewDispatch
            partners={Array.isArray(partners.value) ? partners.value : []}
            sent={(id) => {
              lots.setFilter({ q: "", state: OPEN_LOTS });
              open(id);
            }}
            done={refresh}
          />
        </div>
      )}
      <div role="tabpanel" id={PANEL} aria-labelledby={PANEL + "-tab-" + view}>
        {view === "lots" ? (
          <LotsPanel lots={lots} refresh={refresh} />
        ) : (
          <>
            {partners.value === "error" && (
              <ReadError message="Não foi possível carregar a lista de terceiros." retry={partners.reload} />
            )}
            <PartnerStatement
              filter={statement}
              setFilter={setStatement}
              names={Array.isArray(partners.value) ? partners.value : []}
              revision={revision}
              open={open}
            />
            <LotTotals revision={revision} />
          </>
        )}
      </div>
    </LastAction>
  );
}
