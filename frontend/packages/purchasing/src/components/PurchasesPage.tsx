import React, { useState } from "react";
import { money } from "@erp/shared/format/money";
import { displayQuantity } from "@erp/shared/format/quantity";
import { useDebounced, usePagedRead } from "@erp/shared/reads/usePagedRead";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useAllowed } from "@erp/shared/session/PlantSession";
import { LastAction } from "@erp/shared/ui/EntryArea";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { ReadError } from "@erp/shared/ui/ReadError";
import {
  purchasePaths,
  registerPurchase,
  type Purchase,
  type PurchaseFilter,
  type PurchaseMaterial,
  type PurchaseSummary,
} from "../api";
import { MaterialPrice } from "./MaterialPrice";
import { History } from "./PurchaseHistory";

function PurchaseForm({ materials, done }: Readonly<{ materials: PurchaseMaterial[]; done: () => void }>) {
  const api = useApi();
  const options = materials
    .filter((m) => m.canReceive)
    .map((m) => ({ value: m.id + "|" + m.unitId, label: m.name + " (" + m.unitCode + ")" }));
  return (
    <EntryForm
      command="purchases.register"
      label="Registrar compra"
      fields={[
        { name: "material", label: "Matéria-prima", options },
        { name: "supplier", label: "Fornecedor", maxLength: 160 },
        { name: "date", label: "Data da compra", kind: "date" },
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

function Filters({
  filter,
  set,
  materials,
}: Readonly<{
  filter: PurchaseFilter;
  set: (f: PurchaseFilter) => void;
  materials: PurchaseMaterial[];
}>) {
  return (
    <>
      <label>
        Material{" "}
        <select value={filter.material} onChange={(e) => set({ ...filter, material: e.target.value })}>
          <option value="">Todos</option>
          {materials.map((m) => (
            <option key={m.id} value={m.id}>
              {m.name}
            </option>
          ))}
        </select>
      </label>
      <label>
        Pesquisar fornecedor{" "}
        <input value={filter.supplier} onChange={(e) => set({ ...filter, supplier: e.target.value })} />
      </label>
      <label>
        Data inicial{" "}
        <input type="date" value={filter.from} onChange={(e) => set({ ...filter, from: e.target.value })} />
      </label>
      <label>
        Data final{" "}
        <input type="date" value={filter.until} onChange={(e) => set({ ...filter, until: e.target.value })} />
      </label>
    </>
  );
}

/** Resumo do material filtrado, com o preço em uso. Relido a cada mudança de filtro e a cada registro. */
function Summary({ filter, unit, revision }: Readonly<{ filter: PurchaseFilter; unit: string; revision: number }>) {
  const api = useApi();
  const summary = useRead<PurchaseSummary>(api, purchasePaths.summary(filter), revision);
  const s = summary.value;
  if (s === "error") return <ReadError retry={summary.reload} refusal={summary.refusal} />;
  if (!s) return null;
  return (
    <>
      <p>
        Quantidade: {displayQuantity(s.quantity, unit)}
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
          key={filter.material + ":" + revision}
          materialId={filter.material}
          unit={unit}
          price={s.priceInUse ?? null}
          saved={summary.refresh}
        />
      )}
    </>
  );
}

/** Compras de matéria-prima com resumo de preço por material e estorno único. */
export function PurchasesPage({ purchaseId = "" }: Readonly<{ purchaseId?: string }>) {
  const api = useApi();
  const canWrite = useAllowed("purchases.write.unit", "purchases.write");
  const [selected, setSelected] = useState(purchaseId);
  const materials = useRead<PurchaseMaterial[]>(api, purchasePaths.materials);
  const [filter, setFilter] = useState<PurchaseFilter>({ material: "", supplier: "", from: "", until: "" });
  const supplier = useDebounced(filter.supplier.trim());
  const history = usePagedRead<Purchase>(api, purchasePaths.purchases({ ...filter, supplier }, selected));
  const [revision, setRevision] = useState(0);
  const reload = () => {
    history.refresh();
    setRevision((n) => n + 1);
  };
  if (materials.value === "error" || history.items === "error")
    return (
      <ReadError
        retry={() => {
          materials.reload();
          reload();
        }}
      />
    );
  if (!materials.value || !history.items) return <p>Consultando compras…</p>;
  const all = materials.value;
  const refused = history.refusal !== null;
  // O registro e cada estorno do histórico são ações da mesma tela: só a confirmação da última fica (V09).
  return (
    <LastAction>
      {canWrite && <PurchaseForm materials={all} done={reload} />}
      <h2>Histórico de compras</h2>
      {selected && <button onClick={() => setSelected("")}>Ver todas as compras</button>}
      <Filters filter={filter} set={setFilter} materials={all} />
      {/* A lista recusada já mostra o motivo; o resumo, com o mesmo filtro, só aparece com ele aceito. */}
      {filter.material && !refused && (
        <Summary
          filter={{ ...filter, supplier }}
          unit={all.find((m) => m.id === filter.material)?.unitCode ?? ""}
          revision={revision}
        />
      )}
      <History purchases={history.items} refused={refused} selected={selected} materials={all} done={reload} />
      {history.nav}
    </LastAction>
  );
}
