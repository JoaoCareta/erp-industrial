import React, { useState } from "react";
import { money } from "@erp/shared/format/money";
import { displayQuantity } from "@erp/shared/format/quantity";
import { useRead } from "@erp/shared/reads/useRead";
import { useAllowed, useApi } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { costPaths } from "../api";
import { missingText, type ItemCost } from "../domain/unitCost";

/** O que a ficha descreve: uma unidade do subproduto, uma peça ou o kit do produto. */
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
    <div className="table-scroll">
      <table>
        <thead>
          <tr>
            <th>Item</th>
            <th>Por {per}</th>
            <th>Custo unitário</th>
            <th>Valor</th>
          </tr>
        </thead>
        <tbody>
          {cost.inputs.map((input) => (
            <tr key={input.materialId}>
              <td>{input.name}</td>
              <td>{quantity(input.quantity, input.unitCode)}</td>
              <td>{cell(input.unitCost)}</td>
              <td>{cell(input.amount)}</td>
            </tr>
          ))}
          {cost.stages.map((stage) => (
            <tr key={stage.name}>
              <td>{stage.name}</td>
              <td>{displayQuantity(stage.minutes, "min")}</td>
              <td>{cell(stage.rate, "/h")}</td>
              <td>{cell(stage.amount)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function CostBody({ value, retry, per }: Readonly<{ value: Read; retry: () => void; per: Per }>) {
  if (value === "error")
    return <ReadError retry={retry} message={"Não foi possível calcular o custo por " + per + "."} />;
  if (!value?.cost) return <StatusLine>Calculando o custo…</StatusLine>;
  const { cost } = value;
  return (
    <>
      <p>{cost.version === null ? "Custo do rascunho salvo" : "Custo da V" + cost.version}</p>
      <CostLines cost={cost} per={per} />
      <dl className="order-log">
        {cost.products !== "0.00" && (
          <div>
            <dt>Produtos</dt>
            <dd>{sum(cost.products)}</dd>
          </div>
        )}
        <div>
          <dt>Materiais</dt>
          <dd>{sum(cost.materials)}</dd>
        </div>
        <div>
          <dt>Mão de obra</dt>
          <dd>{sum(cost.labor)}</dd>
        </div>
        <div>
          <dt>Total por {per}</dt>
          <dd>{sum(cost.total)}</dd>
        </div>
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
