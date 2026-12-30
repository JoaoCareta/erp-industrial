import React, { useState } from "react";
import { textLimits } from "@erp/shared/domain/textLimits";
import { todayIn } from "@erp/shared/format/dates";
import { money } from "@erp/shared/format/money";
import { displayQuantity } from "@erp/shared/format/quantity";
import { useDebounced, usePagedRead } from "@erp/shared/reads/usePagedRead";
import { loaded, useRead } from "@erp/shared/reads/useRead";
import { useApi, useAllowed, useNavigate, useTimeZone } from "@erp/shared/session/PlantSession";
import { LastAction } from "@erp/shared/ui/EntryArea";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { ReadError } from "@erp/shared/ui/ReadError";
import { Loading } from "@erp/shared/ui/Loading";
import {
  purchasePaths,
  registerPurchase,
  type Purchase,
  type PurchaseFilter,
  type PurchaseMaterial,
  type PurchaseSummary,
} from "../api";
import { MaterialPrice } from "./MaterialPrice";
import { Filters, noFilter } from "./PurchaseFilters";
import { History } from "./PurchaseHistory";

function PurchaseForm({ materials, done }: Readonly<{ materials: PurchaseMaterial[]; done: () => void }>) {
  const api = useApi();
  const timeZone = useTimeZone();
  const options = materials
    .filter((m) => m.canReceive)
    .map((m) => ({ value: m.id + "|" + m.unitId, label: m.name + " (" + m.unitCode + ")" }));
  return (
    <EntryForm
      command="purchases.register"
      label="Registrar compra"
      fields={[
        { name: "material", label: "Matéria-prima", options },
        { name: "supplier", label: "Fornecedor", maxLength: textLimits.name },
        // A data começa em hoje, no calendário da fábrica.
        { name: "date", label: "Data da compra", kind: "date", defaultValue: todayIn(timeZone) },
        { name: "quantity", label: "Quantidade comprada", kind: "decimal", min: "0.01" },
        // A compra de valor zero é recusada (decisão de 11/12): o valor total começa num centavo, como no servidor.
        { name: "amount", label: "Valor total (R$)", kind: "money", min: "0.01" },
      ]}
      submit={(id, { material, ...values }) => {
        const [materialId, unitId] = String(material).split("|");
        return registerPurchase(api, id, { materialId, unitId, ...values });
      }}
      done={done}
    />
  );
}

type MaterialUnit = Pick<PurchaseMaterial, "unitId" | "unitCode">;

type SummaryProps = {
  summary: ReturnType<typeof useRead<PurchaseSummary>>;
  material: string;
  unit: MaterialUnit;
  revision: number;
};

/** Resumo do material filtrado, com o preço em uso; a página o relê a cada mudança de filtro e a cada registro. */
function Summary({ summary, material, unit, revision }: Readonly<SummaryProps>) {
  const s = summary.value;
  if (s === "error")
    return (
      <ReadError
        message="Não foi possível carregar o resumo do material."
        retry={summary.reload}
        refusal={summary.refusal}
      />
    );
  if (!s) return null;
  return (
    <>
      <p>
        Quantidade: {displayQuantity(s.quantity, unit.unitCode)}
        {s.amount != null && (
          <>
            {" "}
            · Gasto: {money(s.amount)} · Último preço: {s.last == null ? "—" : money(s.last)} · Custo médio:{" "}
            {s.average == null ? "—" : money(s.average)}
          </>
        )}
      </p>
      {/*
       * O resumo não diz qual compra define o preço em uso, só o valor e o dia: toda compra registrada ou estornada (revision)
       * recomeça o Alterar preço, e o aviso de que a compra continua valendo não sobrevive a outra compra do mesmo preço.
       */}
      {s.amount != null && (
        <MaterialPrice
          key={material + ":" + revision}
          materialId={material}
          unitId={unit.unitId}
          unit={unit.unitCode}
          price={s.priceInUse ?? null}
          saved={summary.refresh}
        />
      )}
    </>
  );
}

/**
 * O resumo do filtro e, enquanto o do filtro novo é lido, o último lido do mesmo material: o resumo, o preço em uso e o
 * Alterar preço não piscam a cada filtro (validação de 11/12/2026). Outro material começa sem resumo.
 */
function useSteadySummary(path: string | null, revision: number, material: string) {
  const summary = useRead<PurchaseSummary>(useApi(), path, revision);
  const [last, setLast] = useState<{ material: string; value: PurchaseSummary } | null>(null);
  const fresh = loaded(summary.value);
  if (fresh && fresh !== last?.value) setLast({ material, value: fresh });
  const kept = last?.material === material ? last.value : null;
  return { ...summary, value: summary.value ?? kept };
}

/** O resumo só é lido com um material escolhido e a lista aceita: a recusa da lista já mostra o motivo. */
const summaryPathOf = (filter: PurchaseFilter, refused: boolean) =>
  filter.material && !refused ? purchasePaths.summary(filter) : null;

/** A unidade do material escolhido; vazio em Todos. */
const unitOf = (materials: PurchaseMaterial[], id: string): MaterialUnit =>
  materials.find((m) => m.id === id) ?? { unitId: "", unitCode: "" };

/**
 * Compras de matéria-prima com resumo de preço por material e estorno único. A compra aberta por link ([purchaseId]) vem do
 * endereço: "Ver todas as compras" volta ao endereço de Compras, e recarregar mostra o que se vê.
 */
export function PurchasesPage({ purchaseId: selected = "" }: Readonly<{ purchaseId?: string }>) {
  const api = useApi();
  const navigate = useNavigate();
  const canWrite = useAllowed("purchases.write.unit", "purchases.write");
  const materials = useRead<PurchaseMaterial[]>(api, purchasePaths.materials);
  const [filter, setFilter] = useState(noFilter);
  const supplier = useDebounced(filter.supplier.trim());
  const history = usePagedRead<Purchase>(api, purchasePaths.purchases({ ...filter, supplier }, selected));
  const [revision, setRevision] = useState(0);
  // A lista recusada já mostra o motivo; o resumo, com o mesmo filtro, só é lido com ele aceito.
  const refused = history.refusal !== null;
  const summaryPath = summaryPathOf({ ...filter, supplier }, refused);
  const summary = useSteadySummary(summaryPath, revision, filter.material);
  const reload = () => {
    history.refresh();
    setRevision((n) => n + 1);
  };
  if (materials.value === "error")
    return <ReadError message="Não foi possível carregar as matérias-primas." retry={materials.reload} />;
  if (!materials.value || !history.items) return <Loading>Consultando compras…</Loading>;
  const all = materials.value;
  const searched = Object.values({ ...filter, supplier }).some(Boolean);
  const unit = unitOf(all, filter.material);
  // O registro e cada estorno do histórico são ações da mesma tela: só a confirmação da última fica.
  return (
    <LastAction>
      {canWrite && <PurchaseForm materials={all} done={reload} />}
      <h2>Histórico de compras</h2>
      {selected && (
        <button type="button" onClick={() => navigate({ page: "purchases" })}>
          Ver todas as compras
        </button>
      )}
      <Filters
        filter={filter}
        materials={all}
        price={loaded(summary.value)?.priceInUse ?? null}
        unit={unit.unitCode}
        set={setFilter}
      />
      {summaryPath && <Summary summary={summary} material={filter.material} unit={unit} revision={revision} />}
      <History
        list={history}
        selected={selected !== ""}
        clear={searched ? () => setFilter(noFilter) : undefined}
        materials={all}
        done={reload}
      />
      {history.nav}
    </LastAction>
  );
}
