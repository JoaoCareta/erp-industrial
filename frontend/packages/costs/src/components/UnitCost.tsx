import React, { useState } from "react";
import { money } from "@erp/shared/format/money";
import { displayQuantity } from "@erp/shared/format/quantity";
import { stageName } from "@erp/shared/navigation/routes";
import { useRead } from "@erp/shared/reads/useRead";
import { useAllowed, useApi } from "@erp/shared/session/PlantSession";
import { DataTable } from "@erp/shared/ui/DataTable";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { costPaths } from "../api";
import { missingText, type ItemCost } from "../domain/unitCost";
import "../costs.css";

/** O que a ficha descreve: uma unidade do produto intermediário, uma peça ou o kit do produto. */
type Per = "unidade" | "peça" | "kit";
/** [bundle]: a ficha do kit de produtos (ADR 0028), com o bloco "Custo do kit". */
type Props = { itemId: string; draft?: string; revision?: number; per?: Per; bundle?: boolean };
type Read = { cost: ItemCost | null } | "error" | null;

const cell = (value: string | null, suffix = "") => (value === null ? "—" : money(value) + suffix);
const sum = (value: string | null) => (value === null ? "Indeterminado" : money(value));
/** A peça do produto vai pela quantidade por unidade, sem unidade de medida (composição, 4.4). */
const quantity = (value: string, unitCode: string | null) =>
  unitCode === null ? displayQuantity(value, "").trimEnd() : displayQuantity(value, unitCode);
const title = (per: Per, bundle?: boolean) => {
  if (bundle) return "Custo do kit";
  return per === "kit" ? "Custo do produto" : "Custo por " + per;
};

function CostLines({ cost, per }: Readonly<{ cost: ItemCost; per: Per }>) {
  return (
    <DataTable
      label={"Itens do custo por " + per}
      columns={["Item", "Por " + per, "Custo unitário", "Valor"]}
      rows={[
        ...cost.inputs.map((input) => ({
          id: input.materialId,
          cells: [input.name, quantity(input.quantity, input.unitCode), cell(input.unitCost), cell(input.amount)],
        })),
        ...cost.stages.map((stage) => ({
          id: "stage|" + stage.name,
          cells: [
            stageName(stage.name),
            displayQuantity(stage.minutes, "min"),
            cell(stage.rate, "/h"),
            cell(stage.amount),
          ],
        })),
      ]}
    />
  );
}

function CostBody({ value, retry, per }: Readonly<{ value: Read; retry: () => void; per: Per }>) {
  if (value === "error")
    return <ReadError retry={retry} message={"Não foi possível calcular o custo por " + per + "."} />;
  if (!value?.cost) return <StatusLine>Calculando o custo…</StatusLine>;
  const { cost } = value;
  const totals: [string, string | null][] = [
    ["Materiais", cost.materials],
    ["Mão de obra", cost.labor],
    ["Total por " + per, cost.total],
  ];
  if (cost.products !== "0.00") totals.unshift(["Produtos", cost.products]);
  return (
    <>
      <p>{cost.version === null ? "Custo do rascunho salvo" : "Custo da V" + cost.version}</p>
      <CostLines cost={cost} per={per} />
      <dl className="cost-totals">
        {totals.map(([label, value]) => (
          <div className="price-row" key={label}>
            <dt>{label}</dt>
            <dd>{sum(value)}</dd>
          </div>
        ))}
      </dl>
      {cost.missing.length > 0 && <p role="alert">{missingText(cost.missing)}</p>}
    </>
  );
}

/**
 * Custo por unidade ([per]) calculado da ficha do item: a última publicada ou, com [draft], o rascunho salvo. Só consulta quem
 * abre Custos (`costs.open` no perfil; na unidade sem perfil, a concessão `costs.read`, como a rota); quem não vê o campo de
 * custos recebe nulo do servidor e o bloco não aparece.
 */
export function UnitCost({ itemId, draft, revision = 0, per = "unidade", bundle }: Readonly<Props>) {
  const api = useApi();
  const canOpen = useAllowed("costs.open", "costs.read");
  // Sem escolha, a primeira leitura ainda não disse se a pessoa vê custos: até lá o bloco fica fora da tela.
  const [chosen, setChosen] = useState<string | null>(null);
  const method = chosen ?? "average";
  const result = useRead<{ cost: ItemCost | null }>(
    api,
    canOpen ? costPaths.itemCost(itemId, method, draft) : null,
    revision,
  );
  const value = result.value;
  const hidden = value === null ? chosen === null : value !== "error" && value.cost === null;
  if (!canOpen || hidden) return null;
  return (
    <section className="unit-cost" aria-label={title(per, bundle)}>
      <h4>{title(per, bundle)}</h4>
      <label>
        Custo dos materiais{" "}
        <select value={method} onChange={(e) => setChosen(e.target.value)}>
          <option value="average">Média ponderada</option>
          <option value="last">Última compra</option>
        </select>
      </label>
      <CostBody value={value} retry={result.reload} per={per === "kit" ? "unidade" : per} />
    </section>
  );
}
